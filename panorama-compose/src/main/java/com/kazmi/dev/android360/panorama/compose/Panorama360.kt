/**
 * Kazmi Dev
 *
 * Panorama360: the Jetpack Compose panorama viewer.
 */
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
