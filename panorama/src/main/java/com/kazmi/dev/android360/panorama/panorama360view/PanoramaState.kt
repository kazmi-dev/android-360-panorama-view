package com.kazmi.dev.android360.panorama.panorama360view

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/**
 * Observable state and controls for a [Panorama360] composable.
 *
 * Create it with [rememberPanoramaState] and pass it to [Panorama360] to read the camera or
 * drive it (turn, reset). Controls are no-ops until the composable has entered composition.
 */
@Stable
class PanoramaState {

    internal var view: PanoramaView? = null

    /** Current view direction and zoom; updates on every camera change. */
    var camera by mutableStateOf(PanoramaCamera(0f, 0f, 1f))
        internal set

    /** True once the user has dragged, flung or zoomed since the camera was last reset. */
    val hasUserMovedCamera: Boolean get() = view?.hasUserMovedCamera ?: false

    /** A fling, turn or zoom animation is under way. */
    val isMoving: Boolean get() = view?.isMoving ?: false

    /** Smoothly turns to look along [yaw] (radians), the short way round. A touch cancels it. */
    fun turnTo(yaw: Float, durationMs: Long = 600L) {
        view?.turnTo(yaw, durationMs)
    }

    /** Returns to the default heading, tilt and zoom. */
    fun resetCamera() {
        view?.resetCamera()
    }
}

@Composable
fun rememberPanoramaState(): PanoramaState = remember { PanoramaState() }
