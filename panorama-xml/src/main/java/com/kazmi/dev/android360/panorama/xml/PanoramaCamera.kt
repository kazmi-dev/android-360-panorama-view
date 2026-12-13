/**
 * Kazmi Dev
 *
 * PanoramaCamera: viewing direction and zoom shared by the renderer and the view.
 */
package com.kazmi.dev.android360.panorama.xml

import android.graphics.PointF
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

data class PanoramaCamera(val yaw: Float, val pitch: Float, val verticalFov: Float) {
    private companion object {
        private const val MIN_DEPTH = 0.05f
    }

    fun project(x: Float, y: Float, z: Float, viewWidth: Int, viewHeight: Int, out: PointF): Boolean {
        if (viewWidth == 0 || viewHeight == 0) return false
        val cy = cos(yaw)
        val sy = sin(yaw)
        val cp = cos(pitch)
        val sp = sin(pitch)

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
