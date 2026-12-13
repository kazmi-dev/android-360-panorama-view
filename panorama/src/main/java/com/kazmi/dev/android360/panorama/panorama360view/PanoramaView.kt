package com.kazmi.dev.android360.panorama.panorama360view

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.util.AttributeSet
import android.view.Choreographer
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.TextureView
import android.view.animation.DecelerateInterpolator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.tan

/**
 * Interactive 360° viewer for equirectangular (2:1) panoramas.
 *
 * Built on [TextureView] rather than a SurfaceView/GLSurfaceView so it composes like any other
 * view: it can fade, sit under overlays and live inside a ViewPager2 page without z-order or
 * punch-through issues. Rendering happens on [PanoramaRenderer]'s own GL thread, on demand only.
 *
 * Gestures: drag to look around (the image tracks the finger), fling with inertia, pinch to
 * zoom and double-tap to toggle zoom.
 */
class PanoramaView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : TextureView(context, attrs, defStyleAttr) {

    private companion object {
        /** FOV limits apply to the view's longer side, so portrait and landscape feel alike. */
        private const val DEFAULT_FOV_DEG = 100f
        private const val MIN_FOV_DEG = 35f
        private const val MAX_FOV_DEG = 120f
        private const val DOUBLE_TAP_FOV_DEG = 60f
        private const val MAX_PITCH_RAD = (85.0 * PI / 180.0).toFloat()

        /** Exponential decay rate of fling velocity, per second. Higher stops sooner. */
        private const val FLING_FRICTION = 3.5f
        private const val FLING_STOP_SPEED = 0.02f // rad/s
        private const val MAX_FLING_SPEED = 12f // rad/s
    }

    private var renderer: PanoramaRenderer? = null
    private var image: Bitmap? = null

    /** The bitmap currently shown, or null. */
    val panorama: Bitmap? get() = image

    /** Called on the main thread whenever the view direction or zoom changes. */
    var onCameraChanged: ((PanoramaCamera) -> Unit)? = null

    /** A tap that wasn't part of a drag or pinch, in view coordinates. Return true if handled. */
    var onSingleTap: ((x: Float, y: Float) -> Boolean)? = null

    // Camera, in radians; fov is on the longer side of the view.
    private var yaw = 0f
    private var pitch = 0f
    private var fovDeg = DEFAULT_FOV_DEG

    private var yawVelocity = 0f
    private var pitchVelocity = 0f
    private var lastFlingFrameNanos = 0L
    private var zoomAnimator: ValueAnimator? = null
    private var turnAnimator: ValueAnimator? = null

    /** A fling (the view still coasting after a drag), a turn or a zoom animation is under way. */
    val isMoving: Boolean
        get() = yawVelocity != 0f || pitchVelocity != 0f ||
            turnAnimator?.isRunning == true || zoomAnimator?.isRunning == true

    /** True once the user has dragged, flung or zoomed since the camera was last reset. */
    var hasUserMovedCamera = false
        private set

    private val flingCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            val dt = if (lastFlingFrameNanos == 0L) 0f else (frameTimeNanos - lastFlingFrameNanos) / 1_000_000_000f
            lastFlingFrameNanos = frameTimeNanos

            rotateBy(yawVelocity * dt, pitchVelocity * dt)
            if (abs(pitch) >= MAX_PITCH_RAD) pitchVelocity = 0f

            val decay = exp(-FLING_FRICTION * dt)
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
            turnAnimator?.cancel()
            return true
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            hasUserMovedCamera = true
            if (scaleDetector.isInProgress) return true
            val focal = focalLengthPx()
            rotateBy(distanceX / focal, -distanceY / focal)
            return true
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            if (scaleDetector.isInProgress) return false
            val focal = focalLengthPx()
            yawVelocity = (-velocityX / focal).coerceIn(-MAX_FLING_SPEED, MAX_FLING_SPEED)
            pitchVelocity = (velocityY / focal).coerceIn(-MAX_FLING_SPEED, MAX_FLING_SPEED)
            lastFlingFrameNanos = 0L
            Choreographer.getInstance().postFrameCallback(flingCallback)
            return true
        }

        // onSingleTapUp rather than onSingleTapConfirmed: no double-tap wait before navigating.
        override fun onSingleTapUp(e: MotionEvent): Boolean = onSingleTap?.invoke(e.x, e.y) ?: false

        override fun onDoubleTap(e: MotionEvent): Boolean {
            val target = if (fovDeg > (DEFAULT_FOV_DEG + DOUBLE_TAP_FOV_DEG) / 2f) DOUBLE_TAP_FOV_DEG else DEFAULT_FOV_DEG
            animateFovTo(target)
            return true
        }
    })

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            hasUserMovedCamera = true
            turnAnimator?.cancel()
            zoomAnimator?.cancel()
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
                val newRenderer = PanoramaRenderer()
                renderer = newRenderer
                newRenderer.setImage(image)
                requestRender() // hands over the camera before the first frame
                newRenderer.onSurfaceAvailable(surface, width, height)
            }

            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                renderer?.onSurfaceSizeChanged(width, height)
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
    }

    /**
     * Shows [bitmap] (a software-backed equirectangular image). The view keeps a reference so it
     * can re-upload after its surface is recreated; don't recycle it while it's displayed.
     * Pass [resetCamera] = false to swap in a higher-resolution copy without moving the view.
     * [yawShift] (radians) turns the camera in the same frame the image appears, e.g. to keep
     * facing the same real-world direction when stepping to a photo with a different heading.
     * [lookAtYaw], when given, instead points the camera straight at that direction (e.g. the
     * walking direction), also in the first frame, so there is no visible turn.
     */
    fun setPanorama(bitmap: Bitmap, resetCamera: Boolean, yawShift: Float = 0f, lookAtYaw: Float? = null) {
        image = bitmap
        if (resetCamera) resetCamera()
        if (lookAtYaw != null) {
            stopFling()
            turnAnimator?.cancel()
            yaw = normalizeYaw(lookAtYaw)
        } else if (yawShift != 0f) {
            yaw = normalizeYaw(yaw + yawShift)
        }
        val camera = currentCamera()
        renderer?.setImage(bitmap, camera)
        onCameraChanged?.invoke(camera)
    }

    fun clearPanorama() {
        stopFling()
        zoomAnimator?.cancel()
        image = null
        renderer?.setImage(null)
    }

    fun resetCamera() {
        stopFling()
        zoomAnimator?.cancel()
        turnAnimator?.cancel()
        yaw = 0f
        pitch = 0f
        fovDeg = DEFAULT_FOV_DEG
        hasUserMovedCamera = false
        requestRender()
    }

    /**
     * Smoothly turns to look along [targetYaw] (radians, same convention as the camera's yaw),
     * the short way round. A touch cancels it.
     */
    fun turnTo(targetYaw: Float, durationMs: Long = 600L) {
        stopFling()
        turnAnimator?.cancel()
        val start = yaw
        val delta = Math.IEEEremainder((targetYaw - start).toDouble(), 2 * PI).toFloat()
        if (abs(delta) < 0.01f) return
        turnAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = DecelerateInterpolator()
            addUpdateListener { rotateBy(start + delta * (it.animatedValue as Float) - yaw, 0f) }
            start()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // The vertical FOV depends on the aspect ratio.
        requestRender()
    }

    override fun onDetachedFromWindow() {
        turnAnimator?.cancel()
        stopFling()
        zoomAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    private fun rotateBy(deltaYaw: Float, deltaPitch: Float) {
        yaw = normalizeYaw(yaw + deltaYaw)
        pitch = (pitch + deltaPitch).coerceIn(-MAX_PITCH_RAD, MAX_PITCH_RAD)
        requestRender()
    }

    private fun setFov(value: Float) {
        fovDeg = value.coerceIn(MIN_FOV_DEG, MAX_FOV_DEG)
        requestRender()
    }

    private fun animateFovTo(target: Float) {
        zoomAnimator?.cancel()
        zoomAnimator = ValueAnimator.ofFloat(fovDeg, target).apply {
            duration = 300
            interpolator = DecelerateInterpolator()
            addUpdateListener { setFov(it.animatedValue as Float) }
            start()
        }
    }

    private fun stopFling() {
        Choreographer.getInstance().removeFrameCallback(flingCallback)
        yawVelocity = 0f
        pitchVelocity = 0f
        lastFlingFrameNanos = 0L
    }

    /** Vertical FOV in radians, derived from the longer-side FOV and the view's aspect ratio. */
    private fun verticalFovRad(): Float {
        val fovRad = (fovDeg * PI / 180.0).toFloat()
        if (width == 0 || height == 0 || height >= width) return fovRad
        return 2f * atan(tan(fovRad / 2f) * height / width)
    }

    /** Pixels per radian at the view centre, so drags move the image exactly under the finger. */
    private fun focalLengthPx(): Float = max(height, 1) / 2f / tan(verticalFovRad() / 2f)

    private fun normalizeYaw(value: Float): Float = value % (2f * PI.toFloat())

    private fun currentCamera() = PanoramaCamera(yaw, pitch, verticalFovRad())

    private fun requestRender() {
        val camera = currentCamera()
        renderer?.requestRender(camera)
        onCameraChanged?.invoke(camera)
    }
}
