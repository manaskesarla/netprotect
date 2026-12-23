package com.netprotect.app.recording

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.netprotect.app.Backend
import com.netprotect.app.createBackend
import com.netprotect.app.pairing.HEARTBEAT_MS
import com.netprotect.app.pairing.isDeviceUser

/**
 * Keeps a paired phone's "last seen" time fresh while it records, and reports its removal.
 * Recording never waits for this: without internet it simply carries on.
 */
class DeviceLink private constructor(private val backend: Backend, private val onRemoved: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private var listener: ListenerRegistration? = null
    private var closed = false

    private fun connect() {
        backend.auth.currentUser?.getIdToken(false)?.addOnSuccessListener { token ->
            if (closed) return@addOnSuccessListener
            val document = backend.db.document(
                "households/${token.claims["householdId"]}/devices/${token.claims["deviceId"]}",
            )
            listener = document.addSnapshotListener { snapshot, failure ->
                if (failure?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                    snapshot?.getBoolean("active") == false
                ) {
                    onRemoved()
                }
            }
            val beat = object : Runnable {
                override fun run() {
                    if (closed) return
                    document.update(mapOf("status" to "online", "lastSeenAt" to FieldValue.serverTimestamp()))
                    main.postDelayed(this, HEARTBEAT_MS)
                }
            }
            beat.run()
        }
    }

    fun close() {
        closed = true
        main.removeCallbacksAndMessages(null)
        runCatching { listener?.remove() }
    }

    companion object {
        /** Null for a phone that isn't paired. */
        fun open(context: Context, onRemoved: () -> Unit): DeviceLink? = try {
            val backend = createBackend(context)
            if (!isDeviceUser(backend.auth.currentUser?.uid)) null
            else DeviceLink(backend, onRemoved).also { it.connect() }
        } catch (e: IllegalStateException) {
            Log.w("DeviceLink", "No server is configured", e)
            null
        }
    }
}
