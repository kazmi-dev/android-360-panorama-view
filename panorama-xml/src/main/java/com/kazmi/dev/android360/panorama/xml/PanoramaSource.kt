/**
 * Kazmi Dev
 *
 * PanoramaSource and PanoramaLoadState: where an image comes from and how loading is going.
 */
package com.kazmi.dev.android360.panorama.xml

import android.net.Uri
import androidx.annotation.DrawableRes
import java.io.File
import android.graphics.Bitmap as AndroidBitmap

sealed interface PanoramaSource {
    data class Bitmap(val bitmap: AndroidBitmap) : PanoramaSource

    data class Url(val url: String) : PanoramaSource

    data class UriSource(val uri: Uri) : PanoramaSource

    data class Resource(@DrawableRes val resId: Int) : PanoramaSource

    data class FileSource(val file: File) : PanoramaSource
}

sealed interface PanoramaLoadState {
    data object Idle : PanoramaLoadState

    data object Loading : PanoramaLoadState

    data object Loaded : PanoramaLoadState

    data class Error(val cause: Throwable) : PanoramaLoadState
}
