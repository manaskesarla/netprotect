package com.netprotect.app.alerts

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import com.google.firebase.firestore.FieldValue
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.netprotect.app.Backend
import com.netprotect.app.MainActivity
import com.netprotect.app.R
import com.netprotect.app.createBackend
import com.netprotect.app.pairing.isDeviceUser

const val EXTRA_EVENT = "eventId"
private const val CHANNEL = "alerts"

/** The event a tapped notification asked to see. */
object AlertRequests {
    var eventId: String? by mutableStateOf(null)
}

/** How alerts appear on this viewer phone. */
class AlertSettings(context: Context) {
    private val preferences = context.getSharedPreferences("alerts", Context.MODE_PRIVATE)

    var hideRoomName: Boolean
        get() = preferences.getBoolean("hideRoomName", false)
        set(value) = preferences.edit().putBoolean("hideRoomName", value).apply()
}

fun showPersonAlert(context: Context, title: String, eventId: String) {
    val manager = context.getSystemService(NotificationManager::class.java)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Alerts", NotificationManager.IMPORTANCE_HIGH))
    }
    val open = PendingIntent.getActivity(
        context,
        eventId.hashCode(),
        Intent(context, MainActivity::class.java).putExtra(EXTRA_EVENT, eventId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    fun notice(text: String) = NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_record)
        .setContentTitle(text)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setAutoCancel(true)
        .setContentIntent(open)

    val full = notice(title)
    if (AlertSettings(context).hideRoomName) {
        full.setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(notice(if (title.startsWith("Person")) "Person seen" else "NetProtect alert").build())
    } else {
        full.setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
    }
    manager.notify(eventId, 0, full.build())
}

/** Push messages need a real Firebase project; the local emulators have nothing to send them. */
private fun pushAvailable(backend: Backend) = backend.auth.app.options.projectId?.startsWith("demo-") == false

/** Records where to send the signed-in owner's alerts. */
fun registerForAlerts(backend: Backend) {
    val user = backend.auth.currentUser?.uid ?: return
    if (!pushAvailable(backend) || isDeviceUser(user)) return
    FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
        if (backend.auth.currentUser?.uid != user) return@addOnSuccessListener
        backend.db.document("users/$user/tokens/$token").set(mapOf("at" to FieldValue.serverTimestamp()))
    }
}

/** Before signing out, so this phone stops getting the household's alerts. */
fun stopAlerts(backend: Backend) {
    val user = backend.auth.currentUser?.uid ?: return
    if (!pushAvailable(backend)) return
    // Deleting the address makes it useless even if removing the record fails while offline.
    FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
        backend.db.document("users/$user/tokens/$token").delete()
        FirebaseMessaging.getInstance().deleteToken()
    }
}

class AlertService : FirebaseMessagingService() {
    override fun onNewToken(token: String) = registerForAlerts(createBackend(this))

    override fun onMessageReceived(message: RemoteMessage) {
        val title = message.data["title"]
        val eventId = message.data["eventId"]
        val user = runCatching { createBackend(this).auth.currentUser?.uid }.getOrNull()
        if (title == null || eventId == null || user == null || isDeviceUser(user)) {
            Log.w("AlertService", "Ignored a message")
            return
        }
        showPersonAlert(this, title, eventId)
    }
}
