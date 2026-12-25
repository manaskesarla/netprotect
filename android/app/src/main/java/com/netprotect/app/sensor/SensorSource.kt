package com.netprotect.app.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import kotlin.math.sqrt

/** Where readings come from. Tests use made-up ones. */
interface SensorSource {
    val hasGyroscope: Boolean

    /** False if this phone can't measure movement. */
    fun start(handler: Handler, reading: (Sample) -> Unit): Boolean

    fun stop()
}

private const val EVERY_US = 10_000 // 100 readings a second.

class PhoneSensors(context: Context) : SensorSource, SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val accelerometer = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyroscope = manager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    override val hasGyroscope = gyroscope != null
    private var reading: (Sample) -> Unit = {}
    private var turnRate = 0f

    override fun start(handler: Handler, reading: (Sample) -> Unit): Boolean {
        this.reading = reading
        if (accelerometer == null || !manager.registerListener(this, accelerometer, EVERY_US, 0, handler)) return false
        gyroscope?.let { manager.registerListener(this, it, EVERY_US, 0, handler) }
        return true
    }

    override fun stop() = manager.unregisterListener(this)

    override fun onSensorChanged(event: SensorEvent) {
        val (x, y, z) = event.values
        if (event.sensor.type == Sensor.TYPE_GYROSCOPE) {
            turnRate = sqrt(x * x + y * y + z * z)
        } else {
            reading(Sample(event.timestamp / 1_000_000, x, y, z, turnRate))
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
