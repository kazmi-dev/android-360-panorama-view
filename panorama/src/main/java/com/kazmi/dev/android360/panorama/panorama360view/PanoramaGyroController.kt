package com.kazmi.dev.android360.panorama.panorama360view

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Reports where the back of the phone points, as a yaw/pitch pair in the same convention as
 * [PanoramaCamera] (yaw grows turning right, pitch grows looking up), as if the phone were a
 * window onto the panorama. Roll is ignored.
 *
 * Uses the game rotation vector (gyro + accelerometer, no compass), falling back to the
 * rotation vector. Yaw is relative to an arbitrary start heading, so callers keep their own
 * offset. Needs no permission.
 */
internal class PanoramaGyroController(
    context: Context,
    private val onOrientation: (yaw: Float, pitch: Float) -> Unit,
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val sensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
        ?: sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

    private val rotation = FloatArray(9)
    private var running = false
    private var hasSmoothed = false
    private var smoothYaw = 0f
    private var smoothPitch = 0f

    val isAvailable: Boolean get() = sensor != null

    fun start() {
        if (running || sensor == null) return
        hasSmoothed = false
        running = sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
    }

    fun stop() {
        if (!running) return
        sensorManager.unregisterListener(this)
        running = false
    }

    override fun onSensorChanged(event: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(rotation, event.values)
        // Direction the back camera looks, in world axes (x east, y north, z up): R * (0, 0, -1).
        val fx = -rotation[2]
        val fy = -rotation[5]
        val fz = -rotation[8]
        val pitch = asin(fz.coerceIn(-1f, 1f))
        val yaw = if (hypot(fx, fy) > NEAR_VERTICAL) {
            atan2(fx, fy)
        } else {
            // Looking almost straight up or down the heading is ill-defined, so use where the top
            // of the screen points instead: R * (0, 1, 0).
            val ux = rotation[1]
            val uy = rotation[4]
            if (fz < 0f) atan2(ux, uy) else atan2(-ux, -uy)
        }

        if (!hasSmoothed) {
            smoothYaw = yaw
            smoothPitch = pitch
            hasSmoothed = true
        } else {
            smoothYaw += wrap(yaw - smoothYaw) * SMOOTHING
            smoothPitch += (pitch - smoothPitch) * SMOOTHING
        }
        onOrientation(smoothYaw, smoothPitch)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun wrap(angle: Float): Float {
        var a = angle
        while (a > PI) a -= TWO_PI
        while (a < -PI) a += TWO_PI
        return a
    }

    private companion object {
        private const val TWO_PI = (2.0 * PI).toFloat()
        private const val NEAR_VERTICAL = 0.2f
        private const val SMOOTHING = 0.5f
    }
}
