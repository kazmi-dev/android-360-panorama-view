/**
 * Kazmi Dev
 *
 * PanoramaCoverage: how much of the sphere an image covers, detected or set by hand.
 */
package com.kazmi.dev.android360.panorama.xml

import kotlin.math.abs

sealed class PanoramaCoverage {
    data object Auto : PanoramaCoverage()

    data class Degrees(val horizontal: Float, val vertical: Float) : PanoramaCoverage() {
        init {
            require(horizontal in 1f..360f && vertical in 1f..180f) { "Coverage out of range" }
        }
    }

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

        private const val FULL_SPHERE_TOLERANCE = 0.05f

        private const val PHOTO_HORIZONTAL_DEG = 90.0

        fun inferFromAspect(width: Int, height: Int): Resolved {
            val ratio = width.toFloat() / height.coerceAtLeast(1)
            return when {
                abs(ratio - 2f) <= 2f * FULL_SPHERE_TOLERANCE -> Resolved(TWO_PI, PI_F)

                ratio > 2f -> Resolved(TWO_PI, TWO_PI / ratio)

                else -> {
                    val h = Math.toRadians(PHOTO_HORIZONTAL_DEG).toFloat()
                    Resolved(h, (h / ratio).coerceAtMost(PI_F))
                }
            }
        }
    }
}
