package com.kazmi.dev.android360.panorama.panorama360view

import android.graphics.PointF
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/**
 * Viewing direction of a [PanoramaView], shared by the GL renderer and anything drawn on top
 * of the panorama so both use exactly the same projection.
 *
 * Angles are radians. [yaw] 0 faces the centre of the equirectangular image and grows when
 * turning right; [pitch] grows when looking up; [verticalFov] is the full vertical field of view.
 *
 * World axes: +x is right of the image centre, +y is up and -z points at the image centre.
 */
data class PanoramaCamera(val yaw: Float, val pitch: Float, val verticalFov: Float) {

    private companion object {
        /** Points closer than this in front of the eye (or behind it) aren't projected. */
        private const val MIN_DEPTH = 0.05f
    }

    /**
     * Projects the world point ([x], [y], [z]) onto a view of [viewWidth] x [viewHeight] pixels.
     * Returns false when the point is behind the camera.
     *
     * The basis vectors here must stay in sync with PanoramaRenderer's fragment shader.
     */
    fun project(x: Float, y: Float, z: Float, viewWidth: Int, viewHeight: Int, out: PointF): Boolean {
        if (viewWidth == 0 || viewHeight == 0) return false
        val cy = cos(yaw)
        val sy = sin(yaw)
        val cp = cos(pitch)
        val sp = sin(pitch)

        // right = (cy, 0, sy), up = (-sy*sp, cp, cy*sp), forward = (sy*cp, sp, -cy*cp)
        val camX = x * cy + z * sy
        val camY = -x * sy * sp + y * cp + z * cy * sp
        val depth = x * sy * cp + y * sp - z * cy * cp
        if (depth < MIN_DEPTH) return false

        val tanHalfV = tan(verticalFov / 2f)
        val tanHalfH = tanHalfV * viewWidth / viewHeight
        out.x = (camX / (depth * tanHalfH) + 1f) / 2f * viewWidth
        out.y = (1f - camY / (depth * tanHalfV)) / 2f * viewHeight
        return true
    }
}
