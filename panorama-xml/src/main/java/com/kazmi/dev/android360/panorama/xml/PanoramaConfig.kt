/**
 * Kazmi Dev
 *
 * PanoramaConfig: settings for zoom limits, gestures, colours, fading and image size.
 */
package com.kazmi.dev.android360.panorama.xml

import androidx.annotation.ColorInt

data class PanoramaConfig(

    val initialFovDeg: Float = 100f,

    val minFovDeg: Float = 35f,

    val maxFovDeg: Float = 120f,

    val doubleTapFovDeg: Float = 60f,

    val maxPitchDeg: Float = 85f,

    val flingFriction: Float = 3.5f,

    val maxFlingSpeed: Float = 12f,

    val rotateEnabled: Boolean = true,

    val zoomEnabled: Boolean = true,

    val doubleTapZoomEnabled: Boolean = true,

    val flingEnabled: Boolean = true,

    val invertDrag: Boolean = false,

    @ColorInt val backgroundColor: Int = 0xFF121212.toInt(),

    val coverage: PanoramaCoverage = PanoramaCoverage.Auto,

    val autoRotateSpeedDegPerSec: Float = 6f,

    val autoRotateResumeDelayMs: Long = 2500L,

    val crossfadeDurationMs: Long = 350L,

    val maxImageDimension: Int = 4096,
) {
    init {
        require(minFovDeg > 0f && minFovDeg <= maxFovDeg && maxFovDeg < 180f) { "Invalid FOV range" }
        require(maxPitchDeg in 0f..90f) { "maxPitchDeg must be within 0..90" }
        require(maxImageDimension >= 256) { "maxImageDimension too small" }
    }

    internal val initialFov get() = initialFovDeg.coerceIn(minFovDeg, maxFovDeg)
}
