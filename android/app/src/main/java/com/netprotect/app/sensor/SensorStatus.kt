package com.netprotect.app.sensor

import android.content.Context
import com.netprotect.app.detect.Sensitivity
import kotlinx.coroutines.flow.MutableStateFlow

enum class Phase { Off, Calibrating, Listening }

data class SensorState(
    val phase: Phase = Phase.Off,
    /** How far calibration has got, from 0 to 1. */
    val calibrated: Float = 0f,
    val restarts: Int = 0,
    /** Strength of movement over the last 2 seconds, oldest first, for the graph. */
    val window: List<Float> = emptyList(),
    val threshold: Float = 0f,
    val readingsPerSecond: Int = 0,
    val hasGyroscope: Boolean = false,
    val latest: Detected? = null,
    /** Counts detections, so that the screen can tell two alike apart. */
    val count: Int = 0,
    val moved: Boolean = false,
    val sensitivity: Sensitivity = Sensitivity.Normal,
    val message: String? = null,
)

object SensorStatus {
    val current = MutableStateFlow(SensorState())

    /** True during guided setup: movements are shown here and nobody is alerted. */
    @Volatile var practising = false
}

/** What is remembered across a restart of the app or the phone. */
class SensorWish(context: Context) {
    private val saved = context.getSharedPreferences("sensor", Context.MODE_PRIVATE)

    /** True from Start until Stop. */
    var wanted: Boolean
        get() = saved.getBoolean("wanted", false)
        set(value) = saved.edit().putBoolean("wanted", value).apply()

    var baseline: Baseline?
        get() = saved.getString("baseline", null)?.split(',')?.mapNotNull { it.toDoubleOrNull() }
            ?.takeIf { it.size == 5 }?.let { Baseline(it[0], it[1], it.subList(2, 5)) }
        set(value) = saved.edit()
            .putString("baseline", value?.let { (listOf(it.mean, it.deviation) + it.down).joinToString(",") })
            .apply()

    /** The sensitivity chosen in guided setup, used until the owner chooses another. */
    var sensitivity: Sensitivity
        get() = Sensitivity.of(saved.getString("sensitivity", null))
        set(value) = saved.edit().putString("sensitivity", value.wireName).apply()
}
