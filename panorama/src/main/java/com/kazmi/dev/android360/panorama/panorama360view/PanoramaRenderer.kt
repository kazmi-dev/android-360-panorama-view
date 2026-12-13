package com.kazmi.dev.android360.panorama.panorama360view

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import androidx.core.graphics.scale
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/**
 * Owns a dedicated GL thread that renders a panorama onto a TextureView's SurfaceTexture.
 *
 * Instead of texturing a sphere mesh, a single full-screen quad is drawn and the fragment shader
 * casts a ray per pixel and converts it to longitude/latitude. That gives an exact rectilinear
 * projection with no mesh seams or pole pinching, at a cost of two trig calls per pixel. Images
 * covering only part of the sphere ([PanoramaCoverage]) are mapped onto that patch; the rest
 * shows the background colour.
 *
 * Rendering is on demand: a frame is drawn only when the camera or image changes (and every
 * frame while a crossfade runs). One instance serves one SurfaceTexture, from
 * [onSurfaceAvailable] until [release].
 */
internal class PanoramaRenderer(private val listener: Listener) {

    interface Listener {
        /** The image with this [generation] is on screen. Called on the main thread. */
        fun onImageDisplayed(generation: Int)

        /** Setting up GL or uploading the image failed. Called on the main thread. */
        fun onRenderError(error: Throwable)
    }

    private companion object {
        private const val TAG = "PanoramaRenderer"

        private const val VERTEX_SHADER = """
            attribute vec2 aPosition;
            varying vec2 vNdc;
            void main() {
                vNdc = aPosition;
                gl_Position = vec4(aPosition, 0.0, 1.0);
            }
        """

        private const val FRAGMENT_SHADER = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            varying vec2 vNdc;
            uniform sampler2D uTexture;
            uniform sampler2D uPrevTexture;
            uniform vec3 uRight;
            uniform vec3 uUp;
            uniform vec3 uForward;
            uniform vec2 uTanHalfFov;
            uniform vec2 uCoverage;
            uniform vec2 uPrevCoverage;
            uniform float uMix;
            uniform vec4 uBackground;
            const float PI = 3.14159265359;

            vec4 sampleImage(sampler2D tex, vec2 coverage, float lon, float lat) {
                vec2 uv = vec2(lon / coverage.x + 0.5, 0.5 - lat / coverage.y);
                if (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) return uBackground;
                return texture2D(tex, uv);
            }

            void main() {
                vec3 dir = normalize(uForward
                    + uRight * (vNdc.x * uTanHalfFov.x)
                    + uUp * (vNdc.y * uTanHalfFov.y));
                float lon = atan(dir.x, -dir.z);
                float lat = asin(clamp(dir.y, -1.0, 1.0));
                vec4 current = sampleImage(uTexture, uCoverage, lon, lat);
                if (uMix >= 1.0) {
                    gl_FragColor = current;
                } else {
                    gl_FragColor = mix(sampleImage(uPrevTexture, uPrevCoverage, lon, lat), current, uMix);
                }
            }
        """
    }

    private val thread = HandlerThread("PanoramaRenderer").apply { start() }
    private val handler = Handler(thread.looper)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val drawPending = AtomicBoolean(false)

    @Volatile private var camera = PanoramaCamera(0f, 0f, 1f)
    @Volatile private var backgroundColor = 0xFF121212.toInt()

    // Everything below is touched only on the GL thread.
    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglConfig: EGLConfig? = null
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var surfaceWidth = 0
    private var surfaceHeight = 0

    private var program = 0
    private val textureIds = IntArray(2)
    private var currentIndex = 0
    private var hasTexture = false
    private var maxTextureSize = 2048
    private var positionHandle = 0
    private var rightHandle = 0
    private var upHandle = 0
    private var forwardHandle = 0
    private var tanHalfFovHandle = 0
    private var coverageHandle = 0
    private var prevCoverageHandle = 0
    private var mixHandle = 0
    private var backgroundHandle = 0
    private var textureHandle = 0
    private var prevTextureHandle = 0

    /** Latest image; kept so it can be re-uploaded if the surface (and GL context) is recreated. */
    private var image: Bitmap? = null
    private var imageUploaded = false
    private var coverage = PanoramaCoverage.Resolved(TWO_PI_F, PI_F)
    private var pendingFadeMs = 0L
    private var generation = 0
    private var reportedGeneration = -1

    private var hasPrevious = false
    private var previousCoverage = coverage
    private var fadeStartNanos = 0L
    private var fadeDurationNanos = 1L

    private val quad: FloatBuffer = ByteBuffer.allocateDirect(8 * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
            position(0)
        }

    fun onSurfaceAvailable(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
        handler.post {
            if (!initEgl(surfaceTexture)) return@post
            surfaceWidth = width
            surfaceHeight = height
            imageUploaded = false
            drawFrame()
        }
    }

    fun onSurfaceSizeChanged(width: Int, height: Int) {
        handler.post {
            surfaceWidth = width
            surfaceHeight = height
            drawFrame()
        }
    }

    fun setBackgroundColor(color: Int) {
        backgroundColor = color
        handler.post { drawFrame() }
    }

    /**
     * Takes ownership of [bitmap]; it must be a software (non-HARDWARE) bitmap. Passing the
     * [camera] to use with it keeps the new image from ever being drawn with the old camera.
     * [fadeMs] > 0 crossfades from the image currently shown. [generation] is echoed back to
     * [Listener.onImageDisplayed] once the image is on screen.
     */
    fun setImage(
        bitmap: Bitmap?,
        camera: PanoramaCamera? = null,
        coverage: PanoramaCoverage.Resolved? = null,
        fadeMs: Long = 0L,
        generation: Int = 0,
    ) {
        if (camera != null) this.camera = camera
        handler.post {
            image = bitmap
            if (coverage != null) this.coverage = coverage
            pendingFadeMs = fadeMs
            this.generation = generation
            imageUploaded = false
            drawFrame()
        }
    }

    fun requestRender(camera: PanoramaCamera) {
        this.camera = camera
        if (drawPending.compareAndSet(false, true)) {
            handler.post {
                drawPending.set(false)
                drawFrame()
            }
        }
    }

    /**
     * Tears down EGL, then releases [surfaceTexture] (only safe once no EGL surface targets it)
     * and stops the GL thread. A renderer lives for exactly one surface.
     */
    fun release(surfaceTexture: SurfaceTexture) {
        handler.post {
            releaseEgl()
            image = null
            surfaceTexture.release()
            thread.quitSafely()
        }
    }

    private fun fail(message: String) {
        Log.e(TAG, message)
        val error = IllegalStateException(message)
        mainHandler.post { listener.onRenderError(error) }
    }

    private fun initEgl(surfaceTexture: SurfaceTexture): Boolean {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        if (!EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) {
            fail("eglInitialize failed: 0x${Integer.toHexString(EGL14.eglGetError())}")
            return false
        }

        val configAttributes = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_DEPTH_SIZE, 0,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val configCount = IntArray(1)
        if (!EGL14.eglChooseConfig(eglDisplay, configAttributes, 0, configs, 0, 1, configCount, 0) || configCount[0] == 0) {
            fail("eglChooseConfig failed")
            return false
        }
        eglConfig = configs[0]

        val contextAttributes = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        eglContext = EGL14.eglCreateContext(eglDisplay, eglConfig, EGL14.EGL_NO_CONTEXT, contextAttributes, 0)
        if (eglContext == EGL14.EGL_NO_CONTEXT) {
            fail("eglCreateContext failed: 0x${Integer.toHexString(EGL14.eglGetError())}")
            return false
        }

        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, surfaceTexture, intArrayOf(EGL14.EGL_NONE), 0)
        if (eglSurface == EGL14.EGL_NO_SURFACE || !EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
            val code = EGL14.eglGetError()
            releaseEgl()
            fail("EGL surface setup failed: 0x${Integer.toHexString(code)}")
            return false
        }
        EGL14.eglSwapInterval(eglDisplay, 1)

        val maxSize = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maxSize, 0)
        maxTextureSize = maxSize[0].coerceAtLeast(2048)

        program = buildProgram()
        if (program == 0) {
            fail("Could not build the panorama shader")
            return false
        }
        positionHandle = GLES20.glGetAttribLocation(program, "aPosition")
        rightHandle = GLES20.glGetUniformLocation(program, "uRight")
        upHandle = GLES20.glGetUniformLocation(program, "uUp")
        forwardHandle = GLES20.glGetUniformLocation(program, "uForward")
        tanHalfFovHandle = GLES20.glGetUniformLocation(program, "uTanHalfFov")
        coverageHandle = GLES20.glGetUniformLocation(program, "uCoverage")
        prevCoverageHandle = GLES20.glGetUniformLocation(program, "uPrevCoverage")
        mixHandle = GLES20.glGetUniformLocation(program, "uMix")
        backgroundHandle = GLES20.glGetUniformLocation(program, "uBackground")
        textureHandle = GLES20.glGetUniformLocation(program, "uTexture")
        prevTextureHandle = GLES20.glGetUniformLocation(program, "uPrevTexture")

        GLES20.glGenTextures(2, textureIds, 0)
        for (id in textureIds) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
            // No mipmaps: at viewer FOVs the texture is always magnified, and skipping mipmaps also
            // avoids the derivative artefact that atan() would otherwise cause along the 180° seam.
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        }
        currentIndex = 0
        hasTexture = false
        hasPrevious = false
        return true
    }

    private fun buildProgram(): Int {
        val vertex = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fragment = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
        if (vertex == 0 || fragment == 0) return 0
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vertex)
        GLES20.glAttachShader(program, fragment)
        GLES20.glLinkProgram(program)
        GLES20.glDeleteShader(vertex)
        GLES20.glDeleteShader(fragment)
        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e(TAG, "Program link failed: ${GLES20.glGetProgramInfoLog(program)}")
            GLES20.glDeleteProgram(program)
            return 0
        }
        return program
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e(TAG, "Shader compile failed: ${GLES20.glGetShaderInfoLog(shader)}")
            GLES20.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    private fun uploadImageIfNeeded() {
        if (imageUploaded) return
        imageUploaded = true
        val bitmap = image?.takeUnless { it.isRecycled }
        if (bitmap == null) {
            hasTexture = false
            hasPrevious = false
            return
        }

        val crossfade = pendingFadeMs > 0 && hasTexture
        if (crossfade) {
            // The texture on screen becomes the "previous" one; the other slot receives the new image.
            previousCoverage = coverageOnScreen
            hasPrevious = true
            currentIndex = 1 - currentIndex
        } else {
            hasPrevious = false
        }

        var upload: Bitmap? = null
        try {
            upload = if (bitmap.width > maxTextureSize || bitmap.height > maxTextureSize) {
                val ratio = min(maxTextureSize.toFloat() / bitmap.width, maxTextureSize.toFloat() / bitmap.height)
                bitmap.scale((bitmap.width * ratio).toInt().coerceAtLeast(1), (bitmap.height * ratio).toInt().coerceAtLeast(1))
            } else {
                bitmap
            }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureIds[currentIndex])
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, upload, 0)
            val glError = GLES20.glGetError()
            if (glError != GLES20.GL_NO_ERROR) {
                hasTexture = false
                hasPrevious = false
                fail("Uploading the panorama failed: GL error 0x${Integer.toHexString(glError)}")
                return
            }
        } catch (e: OutOfMemoryError) {
            hasTexture = false
            hasPrevious = false
            mainHandler.post { listener.onRenderError(e) }
            return
        } finally {
            if (upload != null && upload !== bitmap) upload.recycle()
        }

        coverageOnScreen = coverage
        hasTexture = true
        if (hasPrevious) {
            fadeStartNanos = System.nanoTime()
            fadeDurationNanos = (pendingFadeMs * 1_000_000L).coerceAtLeast(1L)
        }
    }

    /** Coverage of the image in the current texture slot; [coverage] is the one waiting to upload. */
    private var coverageOnScreen = coverage

    private fun drawFrame() {
        if (eglSurface == EGL14.EGL_NO_SURFACE || surfaceWidth == 0 || surfaceHeight == 0) return

        uploadImageIfNeeded()

        val bg = backgroundColor
        val bgR = Color.red(bg) / 255f
        val bgG = Color.green(bg) / 255f
        val bgB = Color.blue(bg) / 255f
        val bgA = Color.alpha(bg) / 255f

        GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
        GLES20.glClearColor(bgR, bgG, bgB, bgA)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        var fading = false
        if (hasTexture) {
            var mix = 1f
            if (hasPrevious) {
                val t = (System.nanoTime() - fadeStartNanos).toFloat() / fadeDurationNanos
                if (t >= 1f) {
                    hasPrevious = false
                } else {
                    mix = t * t * (3f - 2f * t) // smoothstep
                    fading = true
                }
            }

            val cam = camera
            val cy = cos(cam.yaw)
            val sy = sin(cam.yaw)
            val cp = cos(cam.pitch)
            val sp = sin(cam.pitch)
            val tanHalfV = tan(cam.verticalFov / 2f)
            val tanHalfH = tanHalfV * surfaceWidth / surfaceHeight
            val previousIndex = if (hasPrevious) 1 - currentIndex else currentIndex

            GLES20.glUseProgram(program)
            GLES20.glUniform3f(rightHandle, cy, 0f, sy)
            GLES20.glUniform3f(upHandle, -sy * sp, cp, cy * sp)
            GLES20.glUniform3f(forwardHandle, sy * cp, sp, -cy * cp)
            GLES20.glUniform2f(tanHalfFovHandle, tanHalfH, tanHalfV)
            GLES20.glUniform2f(coverageHandle, coverageOnScreen.horizontalRad, coverageOnScreen.verticalRad)
            GLES20.glUniform2f(prevCoverageHandle, previousCoverage.horizontalRad, previousCoverage.verticalRad)
            GLES20.glUniform1f(mixHandle, mix)
            GLES20.glUniform4f(backgroundHandle, bgR, bgG, bgB, bgA)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureIds[currentIndex])
            GLES20.glUniform1i(textureHandle, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureIds[previousIndex])
            GLES20.glUniform1i(prevTextureHandle, 1)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)

            GLES20.glEnableVertexAttribArray(positionHandle)
            GLES20.glVertexAttribPointer(positionHandle, 2, GLES20.GL_FLOAT, false, 0, quad)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(positionHandle)
        }

        if (!EGL14.eglSwapBuffers(eglDisplay, eglSurface)) {
            Log.w(TAG, "eglSwapBuffers failed: 0x${Integer.toHexString(EGL14.eglGetError())}")
        }

        if (hasTexture && reportedGeneration != generation) {
            reportedGeneration = generation
            val shown = generation
            mainHandler.post { listener.onImageDisplayed(shown) }
        }
        if (fading) handler.post { drawFrame() }
    }

    private fun releaseEgl() {
        if (eglDisplay == EGL14.EGL_NO_DISPLAY) return
        EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface)
        // Destroying the context frees the program and textures with it.
        if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
        EGL14.eglReleaseThread()
        EGL14.eglTerminate(eglDisplay)
        eglSurface = EGL14.EGL_NO_SURFACE
        eglContext = EGL14.EGL_NO_CONTEXT
        eglDisplay = EGL14.EGL_NO_DISPLAY
        program = 0
        textureIds.fill(0)
        hasTexture = false
        hasPrevious = false
        imageUploaded = false
    }
}

private const val PI_F = Math.PI.toFloat()
private const val TWO_PI_F = 2f * Math.PI.toFloat()
