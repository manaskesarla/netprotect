package com.netprotect.app.recording

import android.content.Context
import android.util.Log
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.netprotect.app.Backend
import com.netprotect.app.createBackend
import com.netprotect.app.pairing.isDeviceUser

/**
 * Notices that a paired phone was removed while it records. Its reports are sent by
 * [com.netprotect.app.health.PhoneHealth].
 * Recording never waits for this: without internet it simply carries on.
 */
class DeviceLink private constructor(private val backend: Backend, private val onRemoved: () -> Unit) {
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
        }
    }

    fun close() {
        closed = true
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
