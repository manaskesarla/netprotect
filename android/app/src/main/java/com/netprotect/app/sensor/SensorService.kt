package com.netprotect.app.sensor

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.netprotect.app.MainActivity
import com.netprotect.app.R
import com.netprotect.app.blackbox.Storing
import com.netprotect.app.detect.Sensitivity
import com.netprotect.app.health.PhoneHealth
import com.netprotect.app.recording.DeviceLink

private const val TAG = "SensorService"
private const val ACTION_STOP = "com.netprotect.app.STOP_LISTENING"
private const val ACTION_CALIBRATE = "com.netprotect.app.CALIBRATE"
private const val CHANNEL = "sensor"
private const val NOTICE = 3
private const val SHOW_EVERY_MS = 100L
private const val TILTED_DEGREES = 25.0
private const val TILTED_FOR_MS = 60_000L

/** Listens for movement of a door or window from Start until Stop, with the screen on or off. */
class SensorService : LifecycleService() {
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("sensors").apply { start() }
    private val readings by lazy { Handler(thread.looper) }
    private var source: SensorSource? = null
    private var events: SensorEvents? = null
    private var link: DeviceLink? = null
    private var storing: Storing? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var listening = false
    private var ownerChoice: String? = null

    // Used only on the sensor thread.
    private var cleaner = Cleaner()
    private var calibrator: Calibrator? = null
    private var detector: Detector? = null
    private val window = ArrayDeque<Pair<Long, Float>>()
    private var shownAt = 0L
    private var tiltedSince: Long? = null
    private var toldMoved = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            SensorWish(this).wanted = false
            finish()
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(
                this,
                NOTICE,
                notice("NetProtect is using the motion sensor."),
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
            )
        } catch (e: RuntimeException) {
            Log.w(TAG, "Android refused to start the sensor service", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!listening && !begin()) return START_NOT_STICKY
        if (intent?.action == ACTION_CALIBRATE) readings.post { calibrate() }
        return START_STICKY
    }

    private fun begin(): Boolean {
        val sensors = sources(applicationContext)
        source = sensors
        readings.post {
            cleaner = Cleaner()
            val saved = SensorWish(this).baseline
            if (saved == null) calibrate() else listen(saved)
        }
        if (!sensors.start(readings, ::read)) {
            SensorStatus.current.value = SensorState(message = "This phone has no working motion sensor.")
            SensorWish(this).wanted = false
            finish()
            return false
        }
        listening = true
        SensorWish(this).wanted = true
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "netprotect:sensor")
            .apply { acquire() }
        events = SensorEvents.open(this)
        storing = Storing.open(this)
        link = DeviceLink.open(this, onSensitivity = { ownerChoice = it }, onRemoved = {
            SensorWish(this).wanted = false
            finish()
        })
        PhoneHealth.hold(this)
        return true
    }

    private fun calibrate() {
        SensorWish(this).baseline = null
        detector = null
        calibrator = Calibrator(calibrationMs)
        toldMoved = false
        update { it.copy(phase = Phase.Calibrating, calibrated = 0f, restarts = 0, moved = false) }
    }

    private fun listen(baseline: Baseline) {
        calibrator = null
        detector = Detector(baseline)
        update { it.copy(phase = Phase.Listening, calibrated = 1f) }
        main.post { PhoneHealth.check(urgent = true) }
    }

    /** The owner's choice wins over what guided setup suggested. */
    private fun sensitivity() = ownerChoice?.let(Sensitivity::of) ?: SensorWish(this).sensitivity

    private fun read(sample: Sample) {
        val strength = cleaner.strength(sample)
        window.addLast(sample.atMs to strength.toFloat())
        while (window.first().first < sample.atMs - WINDOW_MS) window.removeFirst()

        calibrator?.let { calibrating ->
            val baseline = calibrating.add(sample, strength, cleaner.down())
            if (baseline != null) {
                SensorWish(this).baseline = baseline
                listen(baseline)
            }
        }
        detector?.let { found ->
            found.sensitivity = sensitivity()
            found.add(sample, strength)?.let { report(it, sample.atMs) }
            watchTilt(found.baseline, sample.atMs)
        }
        show(sample.atMs)
    }

    private fun report(found: Detected, nowMs: Long) {
        update { it.copy(latest = found, count = it.count + 1) }
        if (SensorStatus.practising) return
        val now = System.currentTimeMillis()
        val limit = threshold(detector!!.baseline, sensitivity())
        // How far past the line it was, not a measured probability.
        val confidence = (found.features.peak / (limit * 3)).coerceIn(0.5, 1.0)
        events?.save(found.kind.wireName, now - (nowMs - found.startedAtMs), now - (nowMs - found.endedAtMs), confidence)
    }

    /** A door swings around an upright hinge, so a lasting tilt means the phone or its mount slipped. */
    private fun watchTilt(baseline: Baseline, atMs: Long) {
        if (tilt(baseline.down, cleaner.down()) < TILTED_DEGREES) {
            tiltedSince = null
            return
        }
        val since = tiltedSince ?: atMs.also { tiltedSince = it }
        if (toldMoved || atMs - since < TILTED_FOR_MS) return
        toldMoved = true
        update { it.copy(moved = true) }
        val now = System.currentTimeMillis()
        events?.save("tamper", now, now, 1.0)
    }

    private fun show(atMs: Long) {
        if (atMs - shownAt < SHOW_EVERY_MS) return
        shownAt = atMs
        val seconds = (window.last().first - window.first().first) / 1000.0
        update {
            it.copy(
                calibrated = calibrator?.done ?: 1f,
                restarts = calibrator?.restarts ?: it.restarts,
                window = window.map { reading -> reading.second },
                threshold = detector?.let { d -> threshold(d.baseline, d.sensitivity).toFloat() } ?: 0f,
                readingsPerSecond = if (seconds > 0.5) ((window.size - 1) / seconds).toInt() else 0,
                hasGyroscope = source?.hasGyroscope == true,
                sensitivity = sensitivity(),
            )
        }
    }

    private fun update(change: (SensorState) -> SensorState) {
        SensorStatus.current.value = change(SensorStatus.current.value)
    }

    private fun notice(text: String): android.app.Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(CHANNEL, "Sensor", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(
            this,
            4,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_record)
            .setContentTitle("Listening for movement")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }

    private fun finish() {
        release()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun release() {
        source?.stop()
        source = null
        readings.removeCallbacksAndMessages(null)
        link?.close()
        link = null
        storing?.close()
        storing = null
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        if (!listening) return
        listening = false
        // Posted, so that a reading being handled now can't bring the old state back.
        readings.post {
            SensorStatus.current.value = SensorState()
            main.post {
                PhoneHealth.check(urgent = true)
                PhoneHealth.release()
            }
        }
    }

    override fun onDestroy() {
        release()
        thread.quitSafely()
        super.onDestroy()
    }

    companion object {
        /** Tests replace these. */
        @Volatile var sources: (Context) -> SensorSource = ::PhoneSensors
        @Volatile var calibrationMs = CALIBRATION_MS

        private fun intent(context: Context) = Intent(context, SensorService::class.java)

        fun start(context: Context) = ContextCompat.startForegroundService(context, intent(context))

        fun calibrate(context: Context) =
            ContextCompat.startForegroundService(context, intent(context).setAction(ACTION_CALIBRATE))

        fun stop(context: Context) {
            context.startService(intent(context).setAction(ACTION_STOP))
        }
    }
}
