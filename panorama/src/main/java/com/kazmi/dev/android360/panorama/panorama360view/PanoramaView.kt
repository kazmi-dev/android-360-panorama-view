package com.kazmi.dev.android360.panorama.panorama360view

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.os.Bundle
import android.os.Parcelable
import android.util.AttributeSet
import android.view.Choreographer
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.TextureView
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tan

/**
 * Interactive viewer for panoramas and ordinary photos, usable from XML or code.
 *
 * Built on [TextureView] rather than a SurfaceView/GLSurfaceView so it composes like any other
 * view: it can fade, sit under overlays and live inside a ViewPager2 page without z-order or
 * punch-through issues. Rendering happens on [PanoramaRenderer]'s own GL thread, on demand only.
 *
 * - **Images:** [load] a [PanoramaSource] (URL, Uri, file, resource, bitmap), or call
 *   [setPanorama] with a bitmap. Full 2:1 equirectangular images wrap all the way round; other
 *   images cover only part of the sphere and the camera stops at their edges ([PanoramaCoverage]).
 * - **Gestures:** drag to look around (the image tracks the finger), fling, pinch to zoom,
 *   double-tap to toggle zoom. Each can be switched off through [config].
 * - **Motion:** [isGyroEnabled] steers by moving the phone; [isAutoRotateEnabled] slowly spins
 *   the view while idle.
 * - **Camera:** read [yaw], [pitch], [fov]; drive them with [setCamera], [lookAt], [turnTo],
 *   [zoomTo] and [resetCamera]. The camera survives rotation and process death.
 * - **Feedback:** [onLoadStateChanged], [onImageDisplayed], [onError], [onCameraChanged].
 */
class PanoramaView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : TextureView(context, attrs, defStyleAttr) {

    private val twoPi = (2.0 * PI).toFloat()

    private var renderer: PanoramaRenderer? = null
    private var image: Bitmap? = null
    private var imageCoverage = PanoramaCoverage.Resolved(twoPi, PI.toFloat())
    private var imageGeneration = 0

    /** Tuning knobs; assigning applies them immediately and re-clamps the camera. */
    var config: PanoramaConfig = PanoramaConfig()
        set(value) {
            field = value
            renderer?.setBackgroundColor(value.backgroundColor)
            if (!cameraInitialised) fovDeg = value.initialFov
            applyConstraints()
            requestRender()
            updateTickers()
        }

    /** Called on the main thread whenever the view direction or zoom changes. */
    var onCameraChanged: ((PanoramaCamera) -> Unit)? = null

    /** A tap that wasn't part of a drag or pinch, in view coordinates. Return true if handled. */
    var onSingleTap: ((x: Float, y: Float) -> Boolean)? = null

    /** Progress of [load]. Always called on the main thread. */
    var onLoadStateChanged: ((PanoramaLoadState) -> Unit)? = null

    /** The current image is on screen for the first time (after [load] or [setPanorama]). */
    var onImageDisplayed: (() -> Unit)? = null

    /** Loading, decoding or GL setup failed. [onLoadStateChanged] reports load failures too. */
    var onError: ((Throwable) -> Unit)? = null

    /** Latest load progress. */
    var loadState: PanoramaLoadState = PanoramaLoadState.Idle
        private set

    /** What [load] was last asked to show, or null if a bitmap was set directly. */
    var source: PanoramaSource? = null
        private set

    /** The bitmap currently handed to the renderer, or null. */
    val panorama: Bitmap? get() = image

    // Camera, in radians; fov is on the longer side of the view.
    private var yaw = 0f
    private var pitch = 0f
    private var fovDeg = config.initialFov
    private var cameraInitialised = false

    /** Heading in degrees, 0 facing the centre of the image, growing as you turn right. */
    val yawDegrees: Float get() = Math.toDegrees(yaw.toDouble()).toFloat()

    /** Tilt in degrees; positive looks up. */
    val pitchDegrees: Float get() = Math.toDegrees(pitch.toDouble()).toFloat()

    /** Field of view in degrees on the view's longer side; smaller is more zoomed in. */
    val fieldOfViewDegrees: Float get() = fovDeg

    private var yawVelocity = 0f
    private var pitchVelocity = 0f
    private var lastFlingFrameNanos = 0L
    private var cameraAnimator: ValueAnimator? = null

    private var loadJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** A fling, a camera animation, auto-rotate or gyro steering is under way. */
    val isMoving: Boolean
        get() = yawVelocity != 0f || pitchVelocity != 0f || cameraAnimator?.isRunning == true ||
            autoRotating || (isGyroEnabled && gyroReceiving)

    /** True once the user has dragged, flung or zoomed since the camera was last reset. */
    var hasUserMovedCamera = false
        private set

    // --- Auto-rotate ---------------------------------------------------------------------------

    private var autoRotating = false
    private var lastInteractionNanos = 0L
    private var lastAutoFrameNanos = 0L
    private var autoTickerRunning = false

    /** Slowly spins the view while it's idle; any touch pauses it for [PanoramaConfig.autoRotateResumeDelayMs]. */
    var isAutoRotateEnabled = false
        set(value) {
            if (field == value) return
            field = value
            lastInteractionNanos = System.nanoTime()
            updateTickers()
        }

    private val autoRotateCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            autoTickerRunning = false
            if (!isAutoRotateEnabled || !isAttachedToWindow || windowVisibility != VISIBLE) {
                autoRotating = false
                return
            }
            val busy = touching || yawVelocity != 0f || pitchVelocity != 0f ||
                cameraAnimator?.isRunning == true || (isGyroEnabled && gyroReceiving) || image == null
            val idleFor = (System.nanoTime() - lastInteractionNanos) / 1_000_000L
            if (!busy && idleFor >= config.autoRotateResumeDelayMs) {
                val dt = if (lastAutoFrameNanos == 0L) 0f else (frameTimeNanos - lastAutoFrameNanos) / 1_000_000_000f
                lastAutoFrameNanos = frameTimeNanos
                autoRotating = true
                if (imageCoverage.isFullWidth) {
                    rotateBy(Math.toRadians(config.autoRotateSpeedDegPerSec.toDouble()).toFloat() * min(dt, 0.1f), 0f)
                } else {
                    autoRotateBounce(min(dt, 0.1f))
                }
            } else {
                autoRotating = false
                lastAutoFrameNanos = 0L
            }
            autoTickerRunning = true
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    /** Partial images can't spin all the way round, so they sweep back and forth instead. */
    private var autoDirection = 1f

    private fun autoRotateBounce(dt: Float) {
        val speed = Math.toRadians(config.autoRotateSpeedDegPerSec.toDouble()).toFloat()
        val before = yaw
        rotateBy(speed * autoDirection * dt, 0f)
        if (abs(yaw - before) < 1e-5f) autoDirection = -autoDirection
    }

    // --- Gyroscope -----------------------------------------------------------------------------

    private var gyro: PanoramaGyroController? = null
    private var gyroReceiving = false
    private var gyroYawOffset = 0f
    private var gyroPitchOffset = 0f
    private var gyroNeedsRebase = true
    private var lastSensorYaw = 0f
    private var lastSensorPitch = 0f

    /** True if the device has a rotation sensor, so [isGyroEnabled] can work. */
    val isGyroSupported: Boolean
        get() = (gyro ?: PanoramaGyroController(context) { _, _ -> }).isAvailable

    /**
     * Steers the camera by moving the phone. Touching the screen pauses it so you can nudge the
     * view; it carries on from wherever you left it.
     */
    var isGyroEnabled = false
        set(value) {
            if (field == value) return
            field = value
            gyroNeedsRebase = true
            updateTickers()
        }

    private fun onGyro(sensorYaw: Float, sensorPitch: Float) {
        gyroReceiving = true
        lastSensorYaw = sensorYaw
        lastSensorPitch = sensorPitch
        if (touching || cameraAnimator?.isRunning == true || yawVelocity != 0f || pitchVelocity != 0f) {
            gyroNeedsRebase = true
            return
        }
        if (gyroNeedsRebase) {
            // Continue from where the camera is now instead of jumping to the phone's absolute heading.
            gyroYawOffset = yaw - sensorYaw
            gyroPitchOffset = pitch - sensorPitch
            gyroNeedsRebase = false
        }
        setLook(sensorYaw + gyroYawOffset, sensorPitch + gyroPitchOffset)
    }

    // --- Flings and gestures -------------------------------------------------------------------

    private var touching = false

    private val flingCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            val dt = if (lastFlingFrameNanos == 0L) 0f else (frameTimeNanos - lastFlingFrameNanos) / 1_000_000_000f
            lastFlingFrameNanos = frameTimeNanos

            val beforeYaw = yaw
            val beforePitch = pitch
            rotateBy(yawVelocity * dt, pitchVelocity * dt)
            // Stop an axis that's pressed against an edge.
            if (abs(pitch - beforePitch) < 1e-6f && abs(pitchVelocity) > 0f && dt > 0f) pitchVelocity = 0f
            if (abs(yaw - beforeYaw) < 1e-6f && abs(yawVelocity) > 0f && dt > 0f && !imageCoverage.isFullWidth) yawVelocity = 0f

            val decay = exp(-config.flingFriction * dt)
            yawVelocity *= decay
            pitchVelocity *= decay

            if (abs(yawVelocity) > FLING_STOP_SPEED || abs(pitchVelocity) > FLING_STOP_SPEED) {
                Choreographer.getInstance().postFrameCallback(this)
            } else {
                stopFling()
            }
        }
    }

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean {
            stopFling()
            cameraAnimator?.cancel()
            return true
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            if (!config.rotateEnabled) return true
            hasUserMovedCamera = true
            if (scaleDetector.isInProgress) return true
            val focal = focalLengthPx()
            val sign = if (config.invertDrag) -1f else 1f
            rotateBy(sign * distanceX / focal, -sign * distanceY / focal)
            return true
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            if (!config.rotateEnabled || !config.flingEnabled || scaleDetector.isInProgress) return false
            val focal = focalLengthPx()
            val sign = if (config.invertDrag) -1f else 1f
            val limit = config.maxFlingSpeed
            yawVelocity = (-sign * velocityX / focal).coerceIn(-limit, limit)
            pitchVelocity = (sign * velocityY / focal).coerceIn(-limit, limit)
            lastFlingFrameNanos = 0L
            Choreographer.getInstance().postFrameCallback(flingCallback)
            return true
        }

        // onSingleTapUp rather than onSingleTapConfirmed: no double-tap wait before navigating.
        override fun onSingleTapUp(e: MotionEvent): Boolean = onSingleTap?.invoke(e.x, e.y) ?: false

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (!config.doubleTapZoomEnabled) return false
            val mid = (config.initialFov + config.doubleTapFovDeg) / 2f
            val target = if (fovDeg > mid) config.doubleTapFovDeg else config.initialFov
            hasUserMovedCamera = true
            animateCameraTo(yaw, pitch, target, 300L)
            return true
        }
    })

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            if (!config.zoomEnabled) return false
            hasUserMovedCamera = true
            cameraAnimator?.cancel()
            stopFling()
            return true
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            setFov(fovDeg / detector.scaleFactor)
            return true
        }
    }).apply { isQuickScaleEnabled = false }

    init {
        isOpaque = true
        surfaceTextureListener = object : SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                val newRenderer = PanoramaRenderer(rendererListener)
                newRenderer.setBackgroundColor(config.backgroundColor)
                renderer = newRenderer
                newRenderer.setImage(image, currentCamera(), imageCoverage, 0L, imageGeneration)
                newRenderer.onSurfaceAvailable(surface, width, height)
            }

            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                renderer?.onSurfaceSizeChanged(width, height)
                applyConstraints()
                requestRender()
            }

            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                // The renderer releases the SurfaceTexture on its GL thread once EGL is done with it.
                renderer?.release(surface)
                renderer = null
                return false
            }

            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
        }
        readAttributes(attrs)
    }

    private val rendererListener = object : PanoramaRenderer.Listener {
        override fun onImageDisplayed(generation: Int) {
            if (generation == imageGeneration) this@PanoramaView.onImageDisplayed?.invoke()
        }

        override fun onRenderError(error: Throwable) {
            this@PanoramaView.onError?.invoke(error)
        }
    }

    // --- Images --------------------------------------------------------------------------------

    /**
     * Loads and shows [newSource] without blocking the UI: decoding and downloading happen off
     * the main thread, and the previous image stays visible (then crossfades) until the new one
     * is ready. Progress is reported through [onLoadStateChanged]. A second call cancels the
     * first. Requesting the source that's already requested does nothing; use [reload] to retry.
     */
    fun load(newSource: PanoramaSource, resetCamera: Boolean = true) {
        if (newSource == source) return
        startLoad(newSource, resetCamera)
    }

    /** Tries the last [load] again, e.g. after a network error. Does nothing if nothing was loaded. */
    fun reload() {
        source?.let { startLoad(it, resetCamera = false) }
    }

    private fun startLoad(newSource: PanoramaSource, resetCamera: Boolean) {
        loadJob?.cancel()
        source = newSource
        setLoadState(PanoramaLoadState.Loading)
        val shouldReset = resetCamera && !keepRestoredCameraOnce
        loadJob = scope.launch {
            try {
                val bitmap = PanoramaImageLoader.load(context, newSource, config.maxImageDimension)
                display(bitmap, shouldReset, 0f, null)
                keepRestoredCameraOnce = false
                setLoadState(PanoramaLoadState.Loaded)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                setLoadState(PanoramaLoadState.Error(e))
                onError?.invoke(e)
            }
        }
    }

    /** Puts the camera back where it was and lets the next image keep it (used when restoring saved state). */
    internal fun restoreCamera(yawDeg: Float, pitchDeg: Float, fovDeg: Float, moved: Boolean) {
        setCamera(yawDeg, pitchDeg, fovDeg)
        hasUserMovedCamera = moved
        keepRestoredCameraOnce = true
    }

    /** Stops any load in progress and clears the image. */
    fun clear() {
        loadJob?.cancel()
        source = null
        clearPanorama()
        setLoadState(PanoramaLoadState.Idle)
    }

    /**
     * Shows [bitmap] directly. Hardware bitmaps are copied; a software one is kept by reference
     * so it can be re-uploaded after the surface is recreated, so don't recycle it while shown.
     * Pass [resetCamera] = false to swap in a higher-resolution copy without moving the view.
     * [yawShift] (radians) turns the camera in the same frame the image appears, e.g. to keep
     * facing the same real-world direction when stepping to a photo with a different heading.
     * [lookAtYaw], when given, instead points the camera straight at that direction, also in the
     * first frame, so there is no visible turn.
     */
    fun setPanorama(bitmap: Bitmap, resetCamera: Boolean, yawShift: Float = 0f, lookAtYaw: Float? = null) {
        loadJob?.cancel()
        source = null
        try {
            display(PanoramaImageLoader.ensureSoftware(bitmap), resetCamera && !keepRestoredCameraOnce, yawShift, lookAtYaw)
            keepRestoredCameraOnce = false
            setLoadState(PanoramaLoadState.Loaded)
        } catch (e: Throwable) {
            setLoadState(PanoramaLoadState.Error(e))
            onError?.invoke(e)
        }
    }

    fun clearPanorama() {
        stopFling()
        cameraAnimator?.cancel()
        image = null
        imageGeneration++
        renderer?.setImage(null, null, null, 0L, imageGeneration)
    }

    private fun display(bitmap: Bitmap, resetCamera: Boolean, yawShift: Float, lookAtYaw: Float?) {
        val hadImage = image != null
        image = bitmap
        imageGeneration++
        imageCoverage = config.coverage.resolve(bitmap.width, bitmap.height)
        if (resetCamera) resetCamera()
        if (lookAtYaw != null) {
            stopFling()
            cameraAnimator?.cancel()
            yaw = lookAtYaw
        } else if (yawShift != 0f) {
            yaw += yawShift
        }
        gyroNeedsRebase = true
        applyConstraints()
        val camera = currentCamera()
        val fade = if (hadImage) config.crossfadeDurationMs else 0L
        renderer?.setImage(bitmap, camera, imageCoverage, fade, imageGeneration)
        onCameraChanged?.invoke(camera)
    }

    private fun setLoadState(state: PanoramaLoadState) {
        loadState = state
        onLoadStateChanged?.invoke(state)
    }

    // --- Camera control ------------------------------------------------------------------------

    /** Sets heading, tilt and zoom at once, in degrees, without animation. Values are clamped to the allowed range. */
    fun setCamera(yawDeg: Float, pitchDeg: Float, fovDeg: Float = this.fovDeg) {
        stopFling()
        cameraAnimator?.cancel()
        yaw = Math.toRadians(yawDeg.toDouble()).toFloat()
        pitch = Math.toRadians(pitchDeg.toDouble()).toFloat()
        this.fovDeg = fovDeg
        cameraInitialised = true
        gyroNeedsRebase = true
        applyConstraints()
        requestRender()
    }

    /**
     * Looks towards [yawDeg]/[pitchDeg] (degrees) and optionally zooms to [fovDeg]. With
     * [animate] the camera glides there the short way round; a touch cancels it.
     */
    fun lookAt(yawDeg: Float, pitchDeg: Float = pitchDegrees, fovDeg: Float? = null, animate: Boolean = true, durationMs: Long = 600L) {
        if (!animate) {
            setCamera(yawDeg, pitchDeg, fovDeg ?: this.fovDeg)
            return
        }
        animateCameraTo(
            Math.toRadians(yawDeg.toDouble()).toFloat(),
            Math.toRadians(pitchDeg.toDouble()).toFloat(),
            fovDeg ?: this.fovDeg,
            durationMs,
        )
    }

    /** Smoothly turns to look along [targetYaw] (radians), the short way round. A touch cancels it. */
    fun turnTo(targetYaw: Float, durationMs: Long = 600L) {
        animateCameraTo(targetYaw, pitch, fovDeg, durationMs)
    }

    /** Zooms to [fovDeg] (smaller is closer), clamped to the configured limits. */
    fun zoomTo(fovDeg: Float, animate: Boolean = true, durationMs: Long = 300L) {
        if (animate) animateCameraTo(yaw, pitch, fovDeg, durationMs) else setCamera(yawDegrees, pitchDegrees, fovDeg)
    }

    /** Returns to the initial heading, tilt and zoom. */
    fun resetCamera() {
        stopFling()
        cameraAnimator?.cancel()
        yaw = 0f
        pitch = 0f
        fovDeg = config.initialFov
        cameraInitialised = true
        hasUserMovedCamera = false
        gyroNeedsRebase = true
        applyConstraints()
        requestRender()
    }

    // --- View plumbing -------------------------------------------------------------------------

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                touching = true
                markInteraction()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                touching = false
                gyroNeedsRebase = true
                markInteraction()
            }
        }
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction(ACTION_TURN_LEFT, "Turn left"))
        info.addAction(AccessibilityNodeInfo.AccessibilityAction(ACTION_TURN_RIGHT, "Turn right"))
        info.addAction(AccessibilityNodeInfo.AccessibilityAction(ACTION_LOOK_UP, "Look up"))
        info.addAction(AccessibilityNodeInfo.AccessibilityAction(ACTION_LOOK_DOWN, "Look down"))
        info.addAction(AccessibilityNodeInfo.AccessibilityAction(ACTION_ZOOM_IN, "Zoom in"))
        info.addAction(AccessibilityNodeInfo.AccessibilityAction(ACTION_ZOOM_OUT, "Zoom out"))
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        val step = 30f
        when (action) {
            ACTION_TURN_LEFT -> lookAt(yawDegrees - step)
            ACTION_TURN_RIGHT -> lookAt(yawDegrees + step)
            ACTION_LOOK_UP -> lookAt(yawDegrees, pitchDegrees + step)
            ACTION_LOOK_DOWN -> lookAt(yawDegrees, pitchDegrees - step)
            ACTION_ZOOM_IN -> zoomTo(fovDeg - 20f)
            ACTION_ZOOM_OUT -> zoomTo(fovDeg + 20f)
            else -> return super.performAccessibilityAction(action, arguments)
        }
        hasUserMovedCamera = true
        return true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // The vertical FOV depends on the aspect ratio, and so do the zoom and pan limits.
        applyConstraints()
        requestRender()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateTickers()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        updateTickers()
    }

    override fun onDetachedFromWindow() {
        cameraAnimator?.cancel()
        stopFling()
        stopTickers()
        super.onDetachedFromWindow()
    }

    /** Cancels any load in progress and background work; the view can't be reused afterwards. */
    fun release() {
        scope.cancel()
        stopTickers()
    }

    private fun markInteraction() {
        lastInteractionNanos = System.nanoTime()
        autoRotating = false
        lastAutoFrameNanos = 0L
    }

    private fun updateTickers() {
        val active = isAttachedToWindow && windowVisibility == VISIBLE
        if (active && isGyroEnabled) {
            val controller = gyro ?: PanoramaGyroController(context, ::onGyro).also { gyro = it }
            controller.start()
        } else {
            gyro?.stop()
            gyroReceiving = false
        }
        if (active && isAutoRotateEnabled) {
            if (!autoTickerRunning) {
                autoTickerRunning = true
                lastAutoFrameNanos = 0L
                Choreographer.getInstance().postFrameCallback(autoRotateCallback)
            }
        } else {
            stopAutoTicker()
        }
    }

    private fun stopAutoTicker() {
        Choreographer.getInstance().removeFrameCallback(autoRotateCallback)
        autoTickerRunning = false
        autoRotating = false
        lastAutoFrameNanos = 0L
    }

    private fun stopTickers() {
        gyro?.stop()
        gyroReceiving = false
        stopAutoTicker()
    }

    // --- Camera maths --------------------------------------------------------------------------

    private fun rotateBy(deltaYaw: Float, deltaPitch: Float) {
        yaw += deltaYaw
        pitch += deltaPitch
        applyConstraints()
        requestRender()
    }

    private fun setLook(newYaw: Float, newPitch: Float) {
        yaw = newYaw
        pitch = newPitch
        applyConstraints()
        requestRender()
    }

    private fun setFov(value: Float) {
        fovDeg = value
        applyConstraints()
        requestRender()
    }

    /** Keeps zoom, heading and tilt inside what the config and the image's coverage allow. */
    private fun applyConstraints() {
        val cfg = config
        val minFov = cfg.minFovDeg
        val maxFov = min(cfg.maxFovDeg, fovLimitForCoverage())
        fovDeg = fovDeg.coerceIn(min(minFov, maxFov), maxFov)

        val vFov = verticalFovRad()
        val hFov = horizontalFovRad()

        val pitchLimit = if (imageCoverage.isFullHeight) {
            Math.toRadians(cfg.maxPitchDeg.toDouble()).toFloat()
        } else {
            max(imageCoverage.verticalRad / 2f - vFov / 2f, 0f)
        }
        pitch = pitch.coerceIn(-pitchLimit, pitchLimit)

        yaw = if (imageCoverage.isFullWidth) {
            // Wrap to (-pi, pi].
            var y = yaw % twoPi
            if (y > PI) y -= twoPi else if (y <= -PI) y += twoPi
            y
        } else {
            val yawLimit = max(imageCoverage.horizontalRad / 2f - hFov / 2f, 0f)
            yaw.coerceIn(-yawLimit, yawLimit)
        }
    }

    /** Largest longer-side FOV at which a partial image still fills the view. */
    private fun fovLimitForCoverage(): Float {
        if (width == 0 || height == 0) return config.maxFovDeg
        var tanHalfV = Float.MAX_VALUE
        val cov = imageCoverage
        if (!cov.isFullHeight && cov.verticalRad < PI.toFloat()) tanHalfV = min(tanHalfV, tan(cov.verticalRad / 2f))
        if (!cov.isFullWidth && cov.horizontalRad < PI.toFloat()) {
            tanHalfV = min(tanHalfV, tan(cov.horizontalRad / 2f) * height / width)
        }
        if (tanHalfV == Float.MAX_VALUE) return config.maxFovDeg
        val vFovMax = 2f * atan(tanHalfV)
        val longer = if (width >= height) 2f * atan(tan(vFovMax / 2f) * width / height) else vFovMax
        return Math.toDegrees(longer.toDouble()).toFloat()
    }

    private fun stopFling() {
        Choreographer.getInstance().removeFrameCallback(flingCallback)
        yawVelocity = 0f
        pitchVelocity = 0f
        lastFlingFrameNanos = 0L
    }

    /** Animates yaw (the short way round), pitch and zoom together. */
    private fun animateCameraTo(targetYaw: Float, targetPitch: Float, targetFov: Float, durationMs: Long) {
        stopFling()
        cameraAnimator?.cancel()
        val startYaw = yaw
        val startPitch = pitch
        val startFov = fovDeg
        val deltaYaw = Math.IEEEremainder((targetYaw - startYaw).toDouble(), 2 * PI).toFloat()
        val deltaPitch = targetPitch - startPitch
        val deltaFov = targetFov - startFov
        if (abs(deltaYaw) < 0.001f && abs(deltaPitch) < 0.001f && abs(deltaFov) < 0.05f) return
        cameraAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val t = it.animatedValue as Float
                yaw = startYaw + deltaYaw * t
                pitch = startPitch + deltaPitch * t
                fovDeg = startFov + deltaFov * t
                applyConstraints()
                requestRender()
            }
            start()
        }
    }

    private fun horizontalFovRad(): Float {
        val v = verticalFovRad()
        if (width == 0 || height == 0) return v
        return 2f * atan(tan(v / 2f) * width / height)
    }

    /** Vertical FOV in radians, derived from the longer-side FOV and the view's aspect ratio. */
    private fun verticalFovRad(): Float {
        val fovRad = (fovDeg * PI / 180.0).toFloat()
        if (width == 0 || height == 0 || height >= width) return fovRad
        return 2f * atan(tan(fovRad / 2f) * height / width)
    }

    /** Pixels per radian at the view centre, so drags move the image exactly under the finger. */
    private fun focalLengthPx(): Float = max(height, 1) / 2f / tan(verticalFovRad() / 2f)

    private fun currentCamera() = PanoramaCamera(yaw, pitch, verticalFovRad())

    private fun requestRender() {
        val camera = currentCamera()
        renderer?.requestRender(camera)
        onCameraChanged?.invoke(camera)
    }

    // --- XML attributes ------------------------------------------------------------------------

    private fun readAttributes(attrs: AttributeSet?) {
        if (attrs == null) return
        val a = context.obtainStyledAttributes(attrs, R.styleable.PanoramaView)
        try {
            val d = PanoramaConfig()
            var coverage: PanoramaCoverage = PanoramaCoverage.Auto
            if (a.hasValue(R.styleable.PanoramaView_panorama_coverageHorizontal) &&
                a.hasValue(R.styleable.PanoramaView_panorama_coverageVertical)
            ) {
                coverage = PanoramaCoverage.Degrees(
                    a.getFloat(R.styleable.PanoramaView_panorama_coverageHorizontal, 360f),
                    a.getFloat(R.styleable.PanoramaView_panorama_coverageVertical, 180f),
                )
            }
            config = PanoramaConfig(
                initialFovDeg = a.getFloat(R.styleable.PanoramaView_panorama_initialFov, d.initialFovDeg),
                minFovDeg = a.getFloat(R.styleable.PanoramaView_panorama_minFov, d.minFovDeg),
                maxFovDeg = a.getFloat(R.styleable.PanoramaView_panorama_maxFov, d.maxFovDeg),
                doubleTapFovDeg = a.getFloat(R.styleable.PanoramaView_panorama_doubleTapFov, d.doubleTapFovDeg),
                maxPitchDeg = a.getFloat(R.styleable.PanoramaView_panorama_maxPitch, d.maxPitchDeg),
                flingFriction = a.getFloat(R.styleable.PanoramaView_panorama_flingFriction, d.flingFriction),
                rotateEnabled = a.getBoolean(R.styleable.PanoramaView_panorama_rotateEnabled, d.rotateEnabled),
                zoomEnabled = a.getBoolean(R.styleable.PanoramaView_panorama_zoomEnabled, d.zoomEnabled),
                doubleTapZoomEnabled = a.getBoolean(R.styleable.PanoramaView_panorama_doubleTapZoomEnabled, d.doubleTapZoomEnabled),
                flingEnabled = a.getBoolean(R.styleable.PanoramaView_panorama_flingEnabled, d.flingEnabled),
                invertDrag = a.getBoolean(R.styleable.PanoramaView_panorama_invertDrag, d.invertDrag),
                backgroundColor = a.getColor(R.styleable.PanoramaView_panorama_backgroundColor, d.backgroundColor),
                coverage = coverage,
                autoRotateSpeedDegPerSec = a.getFloat(R.styleable.PanoramaView_panorama_autoRotateSpeed, d.autoRotateSpeedDegPerSec),
                autoRotateResumeDelayMs = a.getInt(R.styleable.PanoramaView_panorama_autoRotateDelay, d.autoRotateResumeDelayMs.toInt()).toLong(),
                crossfadeDurationMs = a.getInt(R.styleable.PanoramaView_panorama_crossfadeDuration, d.crossfadeDurationMs.toInt()).toLong(),
            )
            isAutoRotateEnabled = a.getBoolean(R.styleable.PanoramaView_panorama_autoRotate, false)
            isGyroEnabled = a.getBoolean(R.styleable.PanoramaView_panorama_gyroEnabled, false)
            val res = a.getResourceId(R.styleable.PanoramaView_panorama_src, 0)
            if (res != 0) post { load(PanoramaSource.Resource(res)) }
        } finally {
            a.recycle()
        }
    }

    // --- State saving --------------------------------------------------------------------------

    /** Set when state was restored, so the first image shown afterwards keeps the restored camera. */
    private var keepRestoredCameraOnce = false

    override fun onSaveInstanceState(): Parcelable {
        return Bundle().apply {
            putParcelable("super", super.onSaveInstanceState())
            putFloat("yaw", yaw)
            putFloat("pitch", pitch)
            putFloat("fov", fovDeg)
            putBoolean("moved", hasUserMovedCamera)
            putBoolean("gyro", isGyroEnabled)
            putBoolean("auto", isAutoRotateEnabled)
        }
    }

    @Suppress("DEPRECATION")
    override fun onRestoreInstanceState(state: Parcelable?) {
        if (state is Bundle) {
            super.onRestoreInstanceState(state.getParcelable("super"))
            yaw = state.getFloat("yaw")
            pitch = state.getFloat("pitch")
            fovDeg = state.getFloat("fov", config.initialFov)
            hasUserMovedCamera = state.getBoolean("moved")
            cameraInitialised = true
            keepRestoredCameraOnce = true
            isGyroEnabled = state.getBoolean("gyro")
            isAutoRotateEnabled = state.getBoolean("auto")
            applyConstraints()
            requestRender()
        } else {
            super.onRestoreInstanceState(state)
        }
    }

    private companion object {
        private const val FLING_STOP_SPEED = 0.02f // rad/s

        private const val ACTION_TURN_LEFT = 0x7E000000 + 1
        private const val ACTION_TURN_RIGHT = 0x7E000000 + 2
        private const val ACTION_LOOK_UP = 0x7E000000 + 3
        private const val ACTION_LOOK_DOWN = 0x7E000000 + 4
        private const val ACTION_ZOOM_IN = 0x7E000000 + 5
        private const val ACTION_ZOOM_OUT = 0x7E000000 + 6
    }
}
