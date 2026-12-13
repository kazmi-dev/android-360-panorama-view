/**
 * Kazmi Dev
 *
 * PanoramaState: state and controls for the Compose viewer.
 */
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

@Stable
class PanoramaState(
    gyroEnabled: Boolean = false,
    autoRotateEnabled: Boolean = false,
) {
    internal var view: PanoramaView? = null
    internal var restoredCamera: FloatArray? = null

    var camera by mutableStateOf(PanoramaCamera(0f, 0f, 1f))
        internal set

    val yawDegrees: Float get() = Math.toDegrees(camera.yaw.toDouble()).toFloat()

    val pitchDegrees: Float get() = Math.toDegrees(camera.pitch.toDouble()).toFloat()

    var fieldOfViewDegrees by mutableFloatStateOf(0f)
        internal set

    var loadState: PanoramaLoadState by mutableStateOf(PanoramaLoadState.Idle)
        internal set

    var isGyroEnabled by mutableStateOf(gyroEnabled)

    var isAutoRotateEnabled by mutableStateOf(autoRotateEnabled)

    var isGyroSupported by mutableStateOf(true)
        internal set

    val hasUserMovedCamera: Boolean get() = view?.hasUserMovedCamera ?: false

    val isMoving: Boolean get() = view?.isMoving ?: false

    fun setCamera(yawDegrees: Float, pitchDegrees: Float, fieldOfViewDegrees: Float? = null) {
        val v = view ?: return
        v.setCamera(yawDegrees, pitchDegrees, fieldOfViewDegrees ?: v.fieldOfViewDegrees)
    }

    fun lookAt(
        yawDegrees: Float,
        pitchDegrees: Float = this.pitchDegrees,
        fieldOfViewDegrees: Float? = null,
        animate: Boolean = true,
        durationMs: Long = 600L,
    ) {
        view?.lookAt(yawDegrees, pitchDegrees, fieldOfViewDegrees, animate, durationMs)
    }

    fun turnTo(yaw: Float, durationMs: Long = 600L) {
        view?.turnTo(yaw, durationMs)
    }

    fun zoomTo(fieldOfViewDegrees: Float, animate: Boolean = true) {
        view?.zoomTo(fieldOfViewDegrees, animate)
    }

    fun retry() {
        view?.reload()
    }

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

@Composable
fun rememberPanoramaState(
    gyroEnabled: Boolean = false,
    autoRotateEnabled: Boolean = false,
): PanoramaState = rememberSaveable(saver = PanoramaState.Saver) {
    PanoramaState(gyroEnabled, autoRotateEnabled)
}
