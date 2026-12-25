package com.netprotect.app.blackbox

import android.content.Context
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.firebase.Timestamp
import com.netprotect.app.Backend
import com.netprotect.app.clips.KEEP_CLIP_MS
import com.netprotect.app.createBackend
import com.netprotect.app.health.HealthState
import com.netprotect.app.health.PhoneHealth
import com.netprotect.app.pairing.isDeviceUser
import java.util.Date
import java.util.concurrent.Executors

private const val TAG = "BlackBox"
private const val SCORE_EVERY_MS = 60_000L

/** Which household and phone this is. */
class Membership(val household: String, val device: String)

/** Calls [then] with this paired phone's IDs, from the sign-in or, offline, from what was remembered. */
fun membership(context: Context, backend: Backend, then: (Membership) -> Unit) {
    val saved = context.getSharedPreferences("pairing", Context.MODE_PRIVATE)
    val household = saved.getString("householdId", null)
    val device = saved.getString("deviceId", null)
    if (household != null && device != null) return then(Membership(household, device))
    backend.auth.currentUser?.getIdToken(false)?.addOnSuccessListener { token ->
        val h = token.claims["householdId"] as? String ?: return@addOnSuccessListener
        val d = token.claims["deviceId"] as? String ?: return@addOnSuccessListener
        saved.edit().putString("householdId", h).putString("deviceId", d).apply()
        then(Membership(h, d))
    }
}

/** A tamper event, written by the phone that noticed, about the camera. */
fun tamperEvent(
    backend: Backend, me: Membership, id: String, cameraId: String, atMs: Long, reason: Reason, quiet: Boolean,
) {
    val at = Timestamp(Date(atMs))
    backend.db.document("households/${me.household}/events/$id").set(
        mapOf(
            "version" to 1, "eventId" to id, "householdId" to me.household, "deviceId" to cameraId,
            "type" to "tamper", "startedAt" to at, "endedAt" to at, "confidence" to 1.0, "clipId" to null,
            "reportedBy" to me.device, "reason" to reason.wireName, "quiet" to quiet,
        ),
    ).addOnFailureListener { Log.w(TAG, "The server refused event $id", it) }
}

/** Records a locked copy: the event, then the clip, which the upload fills in. */
fun announceSaved(backend: Backend, me: Membership, saved: Saved) {
    val clipId = saved.file.name.removeSuffix(".bin")
    val eventId = "evt_" + clipId.removePrefix("clip_")
    val from = saved.pieces.first().atMs
    val to = saved.pieces.last().atMs
    // A quiet event is listed but alerts nobody: the network failed, or an alert has just gone.
    tamperEvent(backend, me, eventId, saved.cameraId, to, saved.reason ?: Reason.Gone, quiet = saved.reason == null)
    backend.db.document("households/${me.household}/clips/$clipId").set(
        mapOf(
            "version" to 1, "clipId" to clipId, "deviceId" to saved.cameraId, "eventId" to eventId,
            "startedAt" to Timestamp(Date(from)), "durationSeconds" to (to - from + PIECE_MS) / 1000.0,
            "source" to "black_box", "uploadStatus" to "waiting",
            "expiresAt" to Timestamp(Date(from + KEEP_CLIP_MS)),
            "sizeBytes" to saved.file.length(), "thumbBytes" to 0, "uploadedBy" to me.device,
            "encryption" to mapOf("method" to METHOD, "keyId" to saved.sessionId),
        ),
    ).addOnFailureListener { Log.w(TAG, "The server refused clip $clipId", it) }
}

/** Fitter phones are chosen to store copies: charging, cool and with space. */
fun score(charging: Boolean, state: HealthState, freeGb: Double) =
    (if (charging) 4 else 0) + (if (state <= HealthState.Normal) 2 else 0) + (if (freeGb > 3) 1 else 0)

/**
 * Stores other cameras' copies while this phone is recording or listening. All of its work is off
 * the main thread.
 */
class Storing private constructor(private val context: Context, private val backend: Backend) {
    private val work = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var keeper: Keeper? = null
    private var peers: Peers? = null
    private var closed = false

    private val publish = object : Runnable {
        override fun run() {
            val reading = PhoneHealth.current.value.reading
            val state = PhoneHealth.current.value.state
            work.execute {
                val identity = Identity()
                peers?.publish(identity.fingerprint, score(reading?.charging == true, state, reading?.freeStorageGb ?: 0.0))
            }
            main.postDelayed(this, SCORE_EVERY_MS)
        }
    }

    private fun start() = membership(context, backend) { me ->
        if (closed) return@membership
        work.execute {
            try {
                val identity = Identity()
                val list = Peers(backend, me.household, me.device).also { peers = it }
                list.start(identity.fingerprint, 0)
                keeper = Keeper(
                    identity, list, NsdFinder(context, search = false), me.device, blackBoxFolder(context),
                    hasNetwork = { context.getSystemService(ConnectivityManager::class.java).activeNetwork != null },
                    save = { saved ->
                        announceSaved(backend, me, saved)
                        queueBlackBoxUpload(context, saved.file.name.removeSuffix(".bin"))
                    },
                ).also { it.start() }
                main.postDelayed(publish, 5_000)
            } catch (e: Exception) {
                Log.w(TAG, "This phone can't store copies", e)
            }
        }
    }

    fun close() {
        closed = true
        main.removeCallbacks(publish)
        work.execute {
            keeper?.close()
            peers?.close()
        }
        work.shutdown()
    }

    companion object {
        /** Null for a phone that isn't paired. */
        fun open(context: Context): Storing? = try {
            val app = context.applicationContext
            val backend = createBackend(app)
            if (!isDeviceUser(backend.auth.currentUser?.uid)) null else Storing(app, backend).also { it.start() }
        } catch (e: IllegalStateException) {
            Log.w(TAG, "No server is configured", e)
            null
        }
    }
}
