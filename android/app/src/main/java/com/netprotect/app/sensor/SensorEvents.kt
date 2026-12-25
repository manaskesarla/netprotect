package com.netprotect.app.sensor

import android.content.Context
import android.util.Log
import com.google.firebase.Timestamp
import com.netprotect.app.Backend
import com.netprotect.app.createBackend
import com.netprotect.app.pairing.isDeviceUser
import java.util.Date
import java.util.UUID

private const val TAG = "SensorEvents"

/**
 * Saves movement events. As with person events, Firestore keeps each write on the phone until the
 * server has it, and the phone chooses the ID, so sending again can't make a second event.
 */
class SensorEvents private constructor(context: Context, private val backend: Backend) {
    private val saved = context.getSharedPreferences("pairing", Context.MODE_PRIVATE)
    private var household = saved.getString("householdId", null)
    private var device = saved.getString("deviceId", null)
    private val waiting = mutableListOf<Map<String, Any?>>()

    init {
        // Remembered, so that an event while offline doesn't depend on a fresh sign-in.
        backend.auth.currentUser?.getIdToken(false)?.addOnSuccessListener { token ->
            synchronized(this) {
                household = token.claims["householdId"] as? String
                device = token.claims["deviceId"] as? String
                saved.edit().putString("householdId", household).putString("deviceId", device).apply()
                waiting.forEach(::write)
                waiting.clear()
            }
        }
    }

    /** [type] is an event type from docs/shared-contracts.md. Times are wall-clock milliseconds. */
    @Synchronized
    fun save(type: String, startedAtMs: Long, endedAtMs: Long, confidence: Double) {
        val id = "evt_" + UUID.randomUUID().toString().replace("-", "")
        val event = mapOf(
            "version" to 1,
            "eventId" to id,
            "type" to type,
            "startedAt" to Timestamp(Date(startedAtMs)),
            "endedAt" to Timestamp(Date(endedAtMs)),
            "confidence" to confidence,
            "clipId" to null,
        )
        if (household == null || device == null) waiting += event else write(event)
    }

    private fun write(event: Map<String, Any?>) {
        val id = event["eventId"] as String
        backend.db.document("households/$household/events/$id")
            .set(event + mapOf("householdId" to household, "deviceId" to device))
            .addOnFailureListener { Log.w(TAG, "The server refused event $id", it) }
    }

    companion object {
        /** Null for a phone that isn't paired: it has no one to tell. */
        fun open(context: Context): SensorEvents? = try {
            val backend = createBackend(context)
            if (!isDeviceUser(backend.auth.currentUser?.uid)) null
            else SensorEvents(context.applicationContext, backend)
        } catch (e: IllegalStateException) {
            Log.w(TAG, "No server is configured", e)
            null
        }
    }
}
