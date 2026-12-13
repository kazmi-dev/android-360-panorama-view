package com.kazmi.dev.android360.panorama.panorama360view

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Interactive 360° viewer for an equirectangular (2:1) [bitmap], for Jetpack Compose.
 *
 * Drag to look around, fling, pinch to zoom, double-tap to toggle zoom. Same engine as the
 * XML [PanoramaView]. [bitmap] must be software-backed (not HARDWARE) and must not be recycled
 * while shown. A new bitmap resets the camera unless [resetCameraOnNewImage] is false.
 *
 * @param state read the camera or drive it (turn, reset); see [rememberPanoramaState].
 * @param onSingleTap a tap that isn't part of a drag or pinch, in view pixels. Return true if handled.
 */
@Composable
fun Panorama360(
    bitmap: Bitmap?,
    modifier: Modifier = Modifier,
    state: PanoramaState = rememberPanoramaState(),
    resetCameraOnNewImage: Boolean = true,
    onSingleTap: ((x: Float, y: Float) -> Boolean)? = null,
) {
    val currentOnSingleTap by rememberUpdatedState(onSingleTap)

    DisposableEffect(state) {
        onDispose { state.view = null }
    }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            PanoramaView(context).apply {
                state.view = this
                onCameraChanged = { state.camera = it }
                this.onSingleTap = { x, y -> currentOnSingleTap?.invoke(x, y) ?: false }
            }
        },
        update = { view ->
            state.view = view
            if (view.panorama !== bitmap) {
                if (bitmap != null) view.setPanorama(bitmap, resetCameraOnNewImage) else view.clearPanorama()
            }
        },
    )
}
