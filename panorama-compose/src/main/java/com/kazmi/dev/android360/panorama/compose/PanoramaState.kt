package com.kazmi.dev.android360.panorama.compose

import com.kazmi.dev.android360.panorama.xml.PanoramaCamera
import com.kazmi.dev.android360.panorama.xml.PanoramaConfig
import com.kazmi.dev.android360.panorama.xml.PanoramaLoadState
import com.kazmi.dev.android360.panorama.xml.PanoramaSource
import com.kazmi.dev.android360.panorama.xml.PanoramaView

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/**
 * Observable state and controls for a [Panorama360] composable.
 *
 * Create it with [rememberPanoramaState] and pass it to [Panorama360] to read the camera and
 * load progress, switch gyro and auto-rotate on and off, or drive the camera. Camera controls do
 * nothing until the composable has entered composition. The camera, gyro and auto-rotate
 * settings survive rotation and process death.
 */
@Stable
class PanoramaState(
    gyroEnabled: Boolean = false,
    autoRotateEnabled: Boolean = false,
) {

    internal var view: PanoramaView? = null
    internal var restoredCamera: FloatArray? = null

    /** Current view direction and zoom; updates on every camera change. */
    var camera by mutableStateOf(PanoramaCamera(0f, 0f, 1f))
        internal set

    /** Heading in degrees, 0 facing the centre of the image, growing as you turn right. */
    val yawDegrees: Float get() = Math.toDegrees(camera.yaw.toDouble()).toFloat()

    /** Tilt in degrees; positive looks up. */
    val pitchDegrees: Float get() = Math.toDegrees(camera.pitch.toDouble()).toFloat()

    /** Field of view in degrees on the view's longer side; smaller is more zoomed in. */
    var fieldOfViewDegrees by mutableFloatStateOf(0f)
        internal set

    /** Progress of loading the image given to [Panorama360]. */
    var loadState: PanoramaLoadState by mutableStateOf(PanoramaLoadState.Idle)
        internal set

    /** Steer by moving the phone. Check [isGyroSupported] before offering this to users. */
    var isGyroEnabled by mutableStateOf(gyroEnabled)

    /** Slowly spin the view while the user isn't touching it. */
    var isAutoRotateEnabled by mutableStateOf(autoRotateEnabled)

    /** False on devices without a rotation sensor; known once the view exists. */
    var isGyroSupported by mutableStateOf(true)
        internal set

    /** True once the user has dragged, flung or zoomed since the camera was last reset. */
    val hasUserMovedCamera: Boolean get() = view?.hasUserMovedCamera ?: false

    /** A fling, animation, auto-rotate or gyro steering is under way. */
    val isMoving: Boolean get() = view?.isMoving ?: false

    /** Sets heading, tilt and zoom at once, in degrees, without animation. */
    fun setCamera(yawDegrees: Float, pitchDegrees: Float, fieldOfViewDegrees: Float? = null) {
        val v = view ?: return
        v.setCamera(yawDegrees, pitchDegrees, fieldOfViewDegrees ?: v.fieldOfViewDegrees)
    }

    /** Looks towards [yawDegrees]/[pitchDegrees], optionally zooming to [fieldOfViewDegrees]. */
    fun lookAt(
        yawDegrees: Float,
        pitchDegrees: Float = this.pitchDegrees,
        fieldOfViewDegrees: Float? = null,
        animate: Boolean = true,
        durationMs: Long = 600L,
    ) {
        view?.lookAt(yawDegrees, pitchDegrees, fieldOfViewDegrees, animate, durationMs)
    }

    /** Smoothly turns to look along [yaw] (radians), the short way round. A touch cancels it. */
    fun turnTo(yaw: Float, durationMs: Long = 600L) {
        view?.turnTo(yaw, durationMs)
    }

    /** Zooms to [fieldOfViewDegrees] (smaller is closer). */
    fun zoomTo(fieldOfViewDegrees: Float, animate: Boolean = true) {
        view?.zoomTo(fieldOfViewDegrees, animate)
    }

    /** Tries loading the current image again after an error. */
    fun retry() {
        view?.reload()
    }

    /** Returns to the initial heading, tilt and zoom. */
    fun resetCamera() {
        view?.resetCamera()
    }

    internal companion object {
        val Saver: Saver<PanoramaState, Any> = listSaver(
            save = {
                listOf(
                    it.yawDegrees, it.pitchDegrees, it.fieldOfViewDegrees,
                    if (it.hasUserMovedCamera) 1f else 0f,
                    if (it.isGyroEnabled) 1f else 0f,
                    if (it.isAutoRotateEnabled) 1f else 0f,
                )
            },
            restore = {
                PanoramaState(gyroEnabled = it[4] > 0f, autoRotateEnabled = it[5] > 0f).apply {
                    if (it[2] > 0f) restoredCamera = floatArrayOf(it[0], it[1], it[2], it[3])
                }
            },
        )
    }
}

/** Remembers a [PanoramaState] across recomposition, rotation and process death. */
@Composable
fun rememberPanoramaState(
    gyroEnabled: Boolean = false,
    autoRotateEnabled: Boolean = false,
): PanoramaState = rememberSaveable(saver = PanoramaState.Saver) {
    PanoramaState(gyroEnabled, autoRotateEnabled)
}
