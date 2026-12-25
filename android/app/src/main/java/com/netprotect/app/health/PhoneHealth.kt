package com.netprotect.app.health

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.util.Log
import com.google.firebase.firestore.FieldValue
import com.netprotect.app.Backend
import com.netprotect.app.createBackend
import com.netprotect.app.blackbox.BlackBoxStatus
import com.netprotect.app.detect.Detection
import com.netprotect.app.detect.PersonWatch
import com.netprotect.app.pairing.isDeviceUser
import com.netprotect.app.recording.RecordingState
import com.netprotect.app.recording.RecordingStatus
import com.netprotect.app.recording.RecordingWish
import com.netprotect.app.recording.ViewAngleStore
import com.netprotect.app.sensor.Phase
import com.netprotect.app.sensor.SensorStatus
import kotlinx.coroutines.flow.MutableStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

private const val READ_EVERY_MS = 2_000L

/** What the phone says about itself right now. Null means it couldn't say. */
data class Reading(
    val batteryPercent: Int?,
    val charging: Boolean,
    val temperature: Double?,
    val freeStorageGb: Double,
    val android: HealthState?,
)

data class Condition(val reading: Reading? = null, val state: HealthState = HealthState.Unknown)

fun readPhone(context: Context): Reading {
    val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    fun value(name: String) = battery?.takeIf { it.hasExtra(name) }?.getIntExtra(name, 0)
    val android = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        when (context.getSystemService(PowerManager::class.java).currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE, PowerManager.THERMAL_STATUS_LIGHT -> HealthState.Normal
            PowerManager.THERMAL_STATUS_MODERATE -> HealthState.Warm
            PowerManager.THERMAL_STATUS_SEVERE -> HealthState.Hot
            else -> HealthState.TooHot
        }
    } else {
        null
    }
    return Reading(
        batteryPercent = batteryPercent(value(BatteryManager.EXTRA_LEVEL) ?: -1, value(BatteryManager.EXTRA_SCALE) ?: 0),
        charging = (value(BatteryManager.EXTRA_PLUGGED) ?: 0) != 0,
        temperature = celsius(value(BatteryManager.EXTRA_TEMPERATURE)),
        freeStorageGb = StatFs(context.filesDir.path).availableBytes / 1e9,
        android = android,
    )
}

private fun utcNow() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
    .apply { timeZone = TimeZone.getTimeZone("UTC") }
    .format(Date())

/**
 * Watches the phone while something holds it open (the camera screen or a recording) and, on a
 * paired phone, sends the health reports. There is one per app, so reports are never doubled.
 */
object PhoneHealth {
    val current = MutableStateFlow(Condition())

    /** Tests put made-up readings here. A phone is never really overheated to try this out. */
    @Volatile var source: (Context) -> Reading = ::readPhone

    private val main = Handler(Looper.getMainLooper())
    private var holders = 0
    private var tracker = HealthTracker()
    private var context: Context? = null
    private var backend: Backend? = null
    private var sentAt: Long? = null
    private var sent: List<Any?>? = null
    private var sentFor: String? = null

    private val tick = object : Runnable {
        override fun run() {
            check()
            main.removeCallbacks(this)
            if (holders > 0) main.postDelayed(this, READ_EVERY_MS)
        }
    }

    /** Call on the main thread, and [release] once for every call. */
    fun hold(from: Context) {
        context = from.applicationContext
        if (holders++ > 0) return
        tracker = HealthTracker()
        backend = try {
            createBackend(from.applicationContext)
        } catch (e: IllegalStateException) {
            Log.w("PhoneHealth", "No server is configured", e)
            null
        }
        tick.run()
    }

    fun release() {
        if (holders == 0 || --holders > 0) return
        main.removeCallbacks(tick)
        current.value = Condition()
    }

    /**
     * Reads the phone now. An [urgent] report is sent even if one has only just gone.
     * Main thread only.
     */
    fun check(urgent: Boolean = false) {
        val context = context ?: return
        val reading = source(context)
        val now = SystemClock.elapsedRealtime()
        val condition = Condition(reading, tracker.read(reading.temperature, reading.android, now))
        current.value = condition
        report(context, condition, now, urgent)
    }

    private fun report(context: Context, condition: Condition, now: Long, urgent: Boolean) {
        val backend = backend ?: return
        val user = backend.auth.currentUser?.takeIf { isDeviceUser(it.uid) } ?: return
        val reading = condition.reading ?: return
        val recording = RecordingStatus.current.value.state == RecordingState.Recording
        val stoppedForHeat = RecordingWish(context).stoppedForHeat
        // A sensor phone reports "on" while it listens.
        val detection = if (SensorStatus.current.value.phase == Phase.Listening) Detection.On else PersonWatch.current.value
        val guarded = BlackBoxStatus.protectedBy.value != null
        val important = listOf(reading.charging, recording, condition.state, stoppedForHeat, detection, guarded)
        if (user.uid != sentFor) sentAt = null
        if (!urgent && !reportDue(sentAt?.let { now - it }, important != sent)) return
        sentAt = now
        sent = important
        sentFor = user.uid

        user.getIdToken(false).addOnSuccessListener { token ->
            val deviceId = token.claims["deviceId"] as? String ?: return@addOnSuccessListener
            val overheated = stoppedForHeat || condition.state == HealthState.TooHot
            val view = ViewAngleStore(context).angles
                ?.let { mapOf("horizontalFov" to it.horizontal, "verticalFov" to it.vertical) }.orEmpty()
            backend.db.document("households/${token.claims["householdId"]}/devices/$deviceId").update(
                mapOf(
                    "status" to if (overheated) "overheated" else "online",
                    "lastSeenAt" to FieldValue.serverTimestamp(),
                    // Only the latest report is kept on the phone's record.
                    "health" to mapOf(
                        "version" to 1,
                        "deviceId" to deviceId,
                        "at" to utcNow(),
                        "batteryPercent" to reading.batteryPercent,
                        "charging" to reading.charging,
                        "batteryTemperature" to reading.temperature,
                        "freeStorageGb" to reading.freeStorageGb,
                        "recording" to recording,
                        "healthState" to condition.state.wireName,
                        "stoppedForHeat" to stoppedForHeat,
                        "detection" to detection.wireName,
                        "protected" to guarded,
                    ) + view,
                ),
            )
        }
    }
}
