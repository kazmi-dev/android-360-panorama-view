package com.kazmi.dev.android360.panorama.panorama360view

import android.net.Uri
import androidx.annotation.DrawableRes
import java.io.File
import android.graphics.Bitmap as AndroidBitmap

/**
 * Where a panorama image comes from. The viewer decodes it off the main thread, downsamples it
 * to [PanoramaConfig.maxImageDimension] and shows it; any ordinary image works, not only 2:1
 * equirectangular ones (see [PanoramaCoverage]).
 */
sealed interface PanoramaSource {

    /** An already-decoded bitmap. Hardware bitmaps are copied automatically. Not recycled for you. */
    data class Bitmap(val bitmap: AndroidBitmap) : PanoramaSource

    /** An http(s) address. Needs the INTERNET permission, which this library declares. */
    data class Url(val url: String) : PanoramaSource

    /** A content://, file:// or http(s):// [Uri]. */
    data class UriSource(val uri: Uri) : PanoramaSource

    /** A drawable or raw image resource. */
    data class Resource(@DrawableRes val resId: Int) : PanoramaSource

    /** A file on disk. */
    data class FileSource(val file: File) : PanoramaSource
}

/** Progress of loading a [PanoramaSource]. */
sealed interface PanoramaLoadState {
    /** Nothing requested. */
    data object Idle : PanoramaLoadState

    /** The image is being fetched or decoded. */
    data object Loading : PanoramaLoadState

    /** The image is decoded and handed to the renderer. */
    data object Loaded : PanoramaLoadState

    /** Loading or rendering failed. */
    data class Error(val cause: Throwable) : PanoramaLoadState
}
