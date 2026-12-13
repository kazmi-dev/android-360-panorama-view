package com.kazmi.dev.android360.panorama.compose

import com.kazmi.dev.android360.panorama.xml.PanoramaCamera
import com.kazmi.dev.android360.panorama.xml.PanoramaConfig
import com.kazmi.dev.android360.panorama.xml.PanoramaLoadState
import com.kazmi.dev.android360.panorama.xml.PanoramaSource
import com.kazmi.dev.android360.panorama.xml.PanoramaView

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Interactive viewer for panoramas and ordinary photos, for Jetpack Compose. Same engine as the
 * XML [PanoramaView].
 *
 * Pass any [PanoramaSource] (URL, Uri, file, resource, bitmap). Full 2:1 equirectangular images
 * wrap all the way round; other images cover part of the sphere and the camera stops at their
 * edges (see [PanoramaCoverage]). Drag to look around, fling, pinch to zoom, double-tap to toggle
 * zoom; each can be turned off through [config].
 *
 * @param source what to show; null clears the viewer. Changing it loads the new image and
 *   crossfades from the old one.
 * @param state read the camera and load progress, switch gyro/auto-rotate, drive the camera;
 *   see [rememberPanoramaState].
 * @param config tuning: zoom limits, gestures, colours, coverage and more.
 * @param resetCameraOnNewImage point the camera back at the start when [source] changes.
 * @param contentDescription what screen readers announce for the viewer.
 * @param onSingleTap a tap that isn't part of a drag or pinch, in view pixels. Return true if handled.
 * @param onImageDisplayed the image is on screen.
 * @param onError loading, decoding or rendering failed.
 * @param loadingContent drawn on top while the image loads.
 * @param errorContent drawn on top when loading fails.
 */
@Composable
fun Panorama360(
    source: PanoramaSource?,
    modifier: Modifier = Modifier,
    state: PanoramaState = rememberPanoramaState(),
    config: PanoramaConfig = PanoramaConfig(),
    resetCameraOnNewImage: Boolean = true,
    contentDescription: String? = null,
    onSingleTap: ((x: Float, y: Float) -> Boolean)? = null,
    onImageDisplayed: (() -> Unit)? = null,
    onError: ((Throwable) -> Unit)? = null,
    loadingContent: (@Composable () -> Unit)? = null,
    errorContent: (@Composable (Throwable) -> Unit)? = null,
) {
    val currentOnSingleTap by rememberUpdatedState(onSingleTap)
    val currentOnImageDisplayed by rememberUpdatedState(onImageDisplayed)
    val currentOnError by rememberUpdatedState(onError)

    Box(modifier) {
        AndroidView(
            modifier = Modifier.matchParentSize(),
            factory = { context ->
                PanoramaView(context).apply {
                    this.config = config
                    state.view = this
                    state.isGyroSupported = isGyroSupported
                    onCameraChanged = {
                        state.camera = it
                        state.fieldOfViewDegrees = fieldOfViewDegrees
                    }
                    this.onSingleTap = { x, y -> currentOnSingleTap?.invoke(x, y) ?: false }
                    onLoadStateChanged = { state.loadState = it }
                    this.onImageDisplayed = { currentOnImageDisplayed?.invoke() }
                    this.onError = { currentOnError?.invoke(it) }
                    state.restoredCamera?.let {
                        restoreCamera(it[0], it[1], it[2], it[3] > 0f)
                        state.restoredCamera = null
                    }
                }
            },
            update = { view ->
                state.view = view
                if (view.config != config) view.config = config
                if (view.contentDescription != contentDescription) view.contentDescription = contentDescription
                if (view.isGyroEnabled != state.isGyroEnabled) view.isGyroEnabled = state.isGyroEnabled
                if (view.isAutoRotateEnabled != state.isAutoRotateEnabled) view.isAutoRotateEnabled = state.isAutoRotateEnabled
                if (source != null) {
                    // load() ignores a source it already has, so recomposing never restarts a failed load.
                    view.load(source, resetCameraOnNewImage)
                } else if (view.source != null || view.panorama != null) {
                    view.clear()
                }
            },
            onRelease = { view ->
                if (state.view === view) state.view = null
                view.release()
            },
        )
        when (val load = state.loadState) {
            PanoramaLoadState.Loading -> loadingContent?.invoke()
            is PanoramaLoadState.Error -> errorContent?.invoke(load.cause)
            else -> Unit
        }
    }
}

/** Convenience for an already-decoded [bitmap]; see the [PanoramaSource] overload. */
@Composable
fun Panorama360(
    bitmap: Bitmap?,
    modifier: Modifier = Modifier,
    state: PanoramaState = rememberPanoramaState(),
    config: PanoramaConfig = PanoramaConfig(),
    resetCameraOnNewImage: Boolean = true,
    contentDescription: String? = null,
    onSingleTap: ((x: Float, y: Float) -> Boolean)? = null,
    onImageDisplayed: (() -> Unit)? = null,
    onError: ((Throwable) -> Unit)? = null,
    loadingContent: (@Composable () -> Unit)? = null,
    errorContent: (@Composable (Throwable) -> Unit)? = null,
) {
    val source = remember(bitmap) { bitmap?.let { PanoramaSource.Bitmap(it) } }
    Panorama360(
        source, modifier, state, config, resetCameraOnNewImage, contentDescription,
        onSingleTap, onImageDisplayed, onError, loadingContent, errorContent,
    )
}
