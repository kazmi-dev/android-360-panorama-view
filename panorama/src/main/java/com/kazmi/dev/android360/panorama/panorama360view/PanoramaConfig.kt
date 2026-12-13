package com.kazmi.dev.android360.panorama.panorama360view

import androidx.annotation.ColorInt

/**
 * Tuning knobs for a panorama viewer. Every value has a sensible default; copy and change only
 * what you need, e.g. `PanoramaConfig(maxFovDeg = 90f, invertDrag = true)`.
 *
 * Field-of-view values apply to the view's longer side, so portrait and landscape feel alike.
 */
data class PanoramaConfig(
    /** Zoom level shown when the camera is reset or an image is first displayed. */
    val initialFovDeg: Float = 100f,
    /** Most zoomed-in field of view. */
    val minFovDeg: Float = 35f,
    /** Most zoomed-out field of view. Partial images may limit it further so no empty edge shows. */
    val maxFovDeg: Float = 120f,
    /** Field of view a double-tap zooms in to. */
    val doubleTapFovDeg: Float = 60f,
    /** How far the user can look up or down, in degrees (full panoramas only; max 90). */
    val maxPitchDeg: Float = 85f,
    /** Exponential decay rate of fling velocity, per second. Higher stops sooner. */
    val flingFriction: Float = 3.5f,
    /** Upper limit on fling speed, radians per second. */
    val maxFlingSpeed: Float = 12f,
    /** Drag with a finger to look around. */
    val rotateEnabled: Boolean = true,
    /** Pinch to zoom. */
    val zoomEnabled: Boolean = true,
    /** Double-tap to toggle zoom. */
    val doubleTapZoomEnabled: Boolean = true,
    /** Keep coasting after a quick swipe. */
    val flingEnabled: Boolean = true,
    /** Reverse the drag direction (the image moves opposite to the finger). */
    val invertDrag: Boolean = false,
    /** Colour shown behind the image and while nothing is loaded. */
    @ColorInt val backgroundColor: Int = 0xFF121212.toInt(),
    /** How much of the sphere the image covers; [PanoramaCoverage.Auto] works it out from the image size. */
    val coverage: PanoramaCoverage = PanoramaCoverage.Auto,
    /** Auto-rotate speed in degrees per second; negative turns the other way. */
    val autoRotateSpeedDegPerSec: Float = 6f,
    /** Idle time after the last touch before auto-rotate resumes. */
    val autoRotateResumeDelayMs: Long = 2500L,
    /** Fade between two images; 0 switches instantly. Ignored on the very first image. */
    val crossfadeDurationMs: Long = 350L,
    /** Larger images loaded from a [PanoramaSource] are downsampled to this size on their longest side. */
    val maxImageDimension: Int = 4096,
) {
    init {
        require(minFovDeg > 0f && minFovDeg <= maxFovDeg && maxFovDeg < 180f) { "Invalid FOV range" }
        require(maxPitchDeg in 0f..90f) { "maxPitchDeg must be within 0..90" }
        require(maxImageDimension >= 256) { "maxImageDimension too small" }
    }

    internal val initialFov get() = initialFovDeg.coerceIn(minFovDeg, maxFovDeg)
}
