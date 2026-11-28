package com.wifiscan.hud

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.sqrt

/**
 * Fallback tracking for phones without ARCore: orientation from the rotation
 * vector sensor, and step-based dead reckoning for position. Each detected step
 * moves the user about 0.65 m along their horizontal heading.
 */
class SensorPose(ctx: Context) : SensorEventListener {
    private val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val rot = FloatArray(9).also { it[0] = 1f; it[4] = 1f; it[8] = 1f }
    private val pos = FloatArray(3)
    @Volatile var hasRotation = false; private set
    @Volatile var steps = 0; private set

    fun start() {
        sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        sm.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_FASTEST) }
    }

    fun stop() = sm.unregisterListener(this)

    fun reset() = synchronized(this) { pos.fill(0f); steps = 0 }

    override fun onSensorChanged(e: SensorEvent) {
        synchronized(this) {
            when (e.sensor.type) {
                Sensor.TYPE_ROTATION_VECTOR -> {
                    SensorManager.getRotationMatrixFromVector(rot, e.values); hasRotation = true
                }
                Sensor.TYPE_STEP_DETECTOR -> {
                    val m = glRot()
                    // Forward = -Z axis of the camera, flattened to the floor.
                    var fx = -m[2]; var fz = -m[8]
                    val l = sqrt(fx * fx + fz * fz)
                    if (l > 1e-3f) { fx /= l; fz /= l; pos[0] += fx * STEP; pos[2] += fz * STEP; steps++ }
                }
            }
        }
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    /** Device->GL-world rotation, row-major 3x3. ENU (x east, y north, z up) -> GL (x, z, -y). */
    private fun glRot(): FloatArray {
        val r = rot
        return floatArrayOf(
            r[0], r[1], r[2],
            r[6], r[7], r[8],
            -r[3], -r[4], -r[5],
        )
    }

    /** Column-major camera->world matrix. */
    fun camWorld(out: FloatArray) = synchronized(this) {
        val m = glRot()
        for (row in 0..2) for (col in 0..2) out[col * 4 + row] = m[row * 3 + col]
        out[3] = 0f; out[7] = 0f; out[11] = 0f
        out[12] = pos[0]; out[13] = pos[1]; out[14] = pos[2]; out[15] = 1f
    }

    companion object { const val STEP = 0.65f }
}
