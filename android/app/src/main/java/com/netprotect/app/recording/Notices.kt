package com.netprotect.app.recording

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.netprotect.app.MainActivity
import com.netprotect.app.R
import com.netprotect.app.sensor.SensorService
import com.netprotect.app.sensor.SensorWish

const val EXTRA_RESUME = "resumeRecording"
const val EXTRA_CONFIRM_STOP = "confirmStop"

const val RECORDING_NOTICE = 1
private const val RESUME_NOTICE = 2
private const val CHANNEL = "recording"

private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java).also {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        // Low importance: it stays visible without making a sound.
        it.createNotificationChannel(NotificationChannel(CHANNEL, "Recording", NotificationManager.IMPORTANCE_LOW))
    }
}

private fun openApp(context: Context, extra: String, code: Int) = PendingIntent.getActivity(
    context,
    code,
    Intent(context, MainActivity::class.java).putExtra(extra, true)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
)

/** The permanent notification shown for as long as the camera is recording. */
fun recordingNotice(context: Context, status: RecordingStatus): Notification {
    manager(context)
    val recording = status.state == RecordingState.Recording
    return NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_record)
        .setContentTitle("${RecordingWish(context).phoneName}: ${if (recording) "Recording" else "Camera starting"}")
        .setContentText(status.message ?: "NetProtect is using the camera.")
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .setUsesChronometer(recording)
        .setWhen(System.currentTimeMillis() - (android.os.SystemClock.elapsedRealtime() - status.startedAtElapsedMs))
        .setShowWhen(recording)
        // Stopping needs a confirmation, so this opens the app instead of stopping at once.
        .addAction(0, "Stop", openApp(context, EXTRA_CONFIRM_STOP, 1))
        .setContentIntent(openApp(context, "open", 2))
        .build()
}

/** Android may not let an app start the camera by itself, so ask the user to tap. */
fun showResumeNotice(context: Context, why: String, title: String = "Recording stopped. Tap to resume") {
    manager(context).notify(
        RESUME_NOTICE,
        NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_record)
            .setContentTitle(title)
            .setContentText(why)
            .setAutoCancel(true)
            .setContentIntent(openApp(context, EXTRA_RESUME, 3))
            .build(),
    )
}

fun clearResumeNotice(context: Context) = manager(context).cancel(RESUME_NOTICE)

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (RecordingWish(context).wanted) showResumeNotice(context, "The phone restarted.")
        // Unlike the camera, the motion sensor may be started without anyone touching the phone.
        if (SensorWish(context).wanted) SensorService.start(context)
    }
}
