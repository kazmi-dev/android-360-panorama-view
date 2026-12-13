package com.kazmi.dev.android360.panorama.panorama360view

import kotlin.math.abs

/**
 * The part of the sphere an image covers. Full equirectangular panoramas cover 360° x 180° and
 * are 2:1; ordinary photos and partial panoramas cover less, and the viewer then stops the
 * camera at the image edges instead of showing empty space.
 */
sealed class PanoramaCoverage {

    /** Worked out from the image's aspect ratio; see [resolve]. */
    data object Auto : PanoramaCoverage()

    /** Exactly this much of the sphere, centred on the view's start direction. */
    data class Degrees(val horizontal: Float, val vertical: Float) : PanoramaCoverage() {
        init {
            require(horizontal in 1f..360f && vertical in 1f..180f) { "Coverage out of range" }
        }
    }

    /** Horizontal and vertical coverage, in radians. */
    internal data class Resolved(val horizontalRad: Float, val verticalRad: Float) {
        val isFullSphere get() = horizontalRad >= TWO_PI - EPS && verticalRad >= PI_F - EPS
        val isFullWidth get() = horizontalRad >= TWO_PI - EPS
        val isFullHeight get() = verticalRad >= PI_F - EPS
    }

    internal fun resolve(width: Int, height: Int): Resolved = when (this) {
        is Degrees -> Resolved(Math.toRadians(horizontal.toDouble()).toFloat(), Math.toRadians(vertical.toDouble()).toFloat())
        Auto -> inferFromAspect(width, height)
    }

    internal companion object {
        private const val PI_F = Math.PI.toFloat()
        private const val TWO_PI = 2f * PI_F
        private const val EPS = 1e-3f

        /** Aspect ratios within this of 2:1 count as a full sphere. */
        private const val FULL_SPHERE_TOLERANCE = 0.05f

        /** A plain photo is shown as a patch about this wide, which suits the default zoom. */
        private const val PHOTO_HORIZONTAL_DEG = 90.0

        fun inferFromAspect(width: Int, height: Int): Resolved {
            val ratio = width.toFloat() / height.coerceAtLeast(1)
            return when {
                // Full equirectangular sphere.
                abs(ratio - 2f) <= 2f * FULL_SPHERE_TOLERANCE -> Resolved(TWO_PI, PI_F)
                // Wide strip: assume it wraps 360° with the same angular size per pixel.
                ratio > 2f -> Resolved(TWO_PI, TWO_PI / ratio)
                // Ordinary photo: a flat patch in front of the viewer.
                else -> {
                    val h = Math.toRadians(PHOTO_HORIZONTAL_DEG).toFloat()
                    Resolved(h, (h / ratio).coerceAtMost(PI_F))
                }
            }
        }
    }
}
