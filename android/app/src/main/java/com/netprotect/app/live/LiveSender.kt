package com.netprotect.app.live

import android.content.Context
import android.util.Log
import androidx.camera.core.ImageProxy
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.ListenerRegistration
import com.netprotect.app.Backend
import com.netprotect.app.createBackend
import com.netprotect.app.health.HealthState
import com.netprotect.app.health.PhoneHealth
import com.netprotect.app.pairing.isDeviceUser
import kotlinx.coroutines.flow.MutableStateFlow
import org.webrtc.DataChannel
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnection
import org.webrtc.SessionDescription
import org.webrtc.VideoFrame
import org.webrtc.VideoSource
import org.webrtc.VideoTrack

private const val TAG = "LiveSender"
private const val TICK_MS = 2_000L
private const val SEEN_EVERY_MS = 20_000L
private const val CONNECT_WITHIN_MS = 30_000L
/** Short enough that the camera stops sending within 10 seconds of a viewer vanishing. */
private const val GIVE_UP_AFTER_MS = 4_000L

/**
 * The camera's end of live view. While the phone records, it answers viewers' requests with the
 * frames the camera is already producing. Recording never waits for any of this.
 */
class LiveSender private constructor(private val context: Context, private val backend: Backend) {
    private val main = Rtc.main
    private val peers = mutableMapOf<String, Peer>()
    private var listener: ListenerRegistration? = null
    private var closed = false

    private val lock = Any()
    private var sources = emptyList<VideoSource>()

    private val tick = object : Runnable {
        override fun run() {
            peers.values.toList().forEach { it.check() }
            main.postDelayed(this, TICK_MS)
        }
    }

    private fun connect() {
        backend.auth.currentUser?.getIdToken(false)?.addOnSuccessListener { token ->
            if (closed) return@addOnSuccessListener
            val sessions = backend.db.collection("households/${token.claims["householdId"]}/sessions")
            listener = sessions.whereEqualTo("deviceId", token.claims["deviceId"])
                .addSnapshotListener { snapshot, _ ->
                    val records = snapshot?.documents ?: return@addSnapshotListener
                    records.forEach(::follow)
                    val ids = records.map { it.id }.toSet()
                    peers.keys.filter { it !in ids }.forEach { peers.remove(it)?.dispose() }
                }
            tick.run()
        }
    }

    private fun follow(record: DocumentSnapshot) {
        val state = record.getString("state")
        val peer = peers[record.id]
        when {
            state == "ended" || state == "failed" -> peers.remove(record.id)?.dispose()
            peer != null -> peer.follow(record)
            state == "requested" -> {
                val quality = Quality.entries.firstOrNull { it.wireName == record.getString("quality") } ?: Quality.Grid
                Peer(record, quality).also { peers[record.id] = it }.start()
            }
            // Left over from before recording restarted; the viewer will ask again.
            !record.metadata.isFromCache -> record.reference.update("state", "ended")
        }
    }

    /** Called for every camera frame, on the camera's thread. The caller closes the image. */
    fun frame(image: ImageProxy) {
        synchronized(lock) {
            if (sources.isEmpty()) return
            val frame = VideoFrame(image.toI420(), image.imageInfo.rotationDegrees, image.imageInfo.timestamp)
            sources.forEach { source -> source.capturerObserver.onFrameCaptured(frame) }
            frame.release()
        }
    }

    /** Stops every stream. [reason] tells viewers why. */
    fun close(reason: String? = null) {
        if (closed) return
        closed = true
        main.removeCallbacks(tick)
        listener?.remove()
        peers.values.toList().forEach { it.end(reason) }
        peers.clear()
    }

    private inner class Peer(record: DocumentSnapshot, private val wanted: Quality) {
        private val id = record.id
        private val reference = record.reference
        private var connection: PeerConnection? = null
        private var source: VideoSource? = null
        private var track: VideoTrack? = null
        /** Set for a viewer of older footage, who gets files instead of the camera's frames. */
        private var footage: FootageServer? = null
        private val older = record.getString("kind") == "recordings"
        /** Set for a viewer of the 3D house, who gets only where people are. */
        private var positions: PositionsServer? = null
        private val wantsPositions = record.getString("kind") == "positions"
        private var counted = false
        private var sending: Quality? = null
        private var answered = false
        private var connected = false
        private val used = mutableSetOf<String>()
        private var latest = record
        private val startedAt = android.os.SystemClock.elapsedRealtime()
        private var seenAt = 0L
        private var gone = false
        private val giveUp = Runnable { finish() }

        fun start() {
            markSeen()
            backend.functions.getHttpsCallable("relayAccess").call(mapOf("sessionId" to id))
                // A direct connection is still worth trying when there's no relay.
                .addOnCompleteListener { reply ->
                    if (gone) return@addOnCompleteListener
                    runCatching { offer(iceServers(if (reply.isSuccessful) reply.result.getData() else null)) }
                        .onFailure { Log.w(TAG, "Could not start stream $id", it); finish("failed") }
                }
        }

        private fun offer(servers: List<PeerConnection.IceServer>) {
            val peer = Rtc.connect(
                context,
                servers,
                onCandidate = { if (!gone) reference.update("cameraCandidates", FieldValue.arrayUnion(it.toRecord())) },
                onState = ::changed,
            )
            connection = peer
            if (older) {
                footage = FootageServer(context, peer.createDataChannel("recordings", DataChannel.Init()))
            } else if (wantsPositions) {
                positions = PositionsServer(peer.createDataChannel("positions", DataChannel.Init()))
            } else {
                val factory = Rtc.factory(context)
                val video = factory.createVideoSource(false)
                source = video
                video.capturerObserver.onCapturerStarted(true)
                adapt()
                track = factory.createVideoTrack("camera", video).also { peer.addTrack(it, listOf("camera")) }
                synchronized(lock) { sources = sources + video }
            }
            counted = true
            watching.value += 1

            val failed = { finish("failed") }
            peer.createOffer(
                Rtc.observer(failed) { offer ->
                    if (gone) return@observer
                    peer.setLocalDescription(
                        Rtc.observer(failed) {
                            if (!gone) reference.update(mapOf("offer" to offer!!.description, "state" to "connecting"))
                        },
                        offer,
                    )
                },
                MediaConstraints(),
            )
        }

        fun follow(record: DocumentSnapshot) {
            latest = record
            val peer = connection ?: return
            val answer = record.getString("answer") ?: return
            if (!answered) {
                answered = true
                peer.setRemoteDescription(
                    Rtc.observer({ finish("failed") }) { if (!gone) follow(latest) },
                    SessionDescription(SessionDescription.Type.ANSWER, answer),
                )
                return
            }
            if (peer.remoteDescription != null) {
                newCandidates(record.get("viewerCandidates"), used).forEach { peer.addIceCandidate(it) }
            }
        }

        private fun changed(state: PeerConnection.PeerConnectionState) {
            if (gone) return
            when (state) {
                PeerConnection.PeerConnectionState.CONNECTED -> {
                    connected = true
                    main.removeCallbacks(giveUp)
                }
                PeerConnection.PeerConnectionState.DISCONNECTED -> main.postDelayed(giveUp, GIVE_UP_AFTER_MS)
                PeerConnection.PeerConnectionState.FAILED -> finish()
                else -> Unit
            }
        }

        fun check() {
            val now = android.os.SystemClock.elapsedRealtime()
            adapt()
            if (!connected && now - startedAt > CONNECT_WITHIN_MS) finish("failed")
            else if (now - seenAt >= SEEN_EVERY_MS) markSeen()
        }

        private fun markSeen() {
            seenAt = android.os.SystemClock.elapsedRealtime()
            reference.update("seenAt", FieldValue.serverTimestamp())
        }

        private fun adapt() {
            val quality = sentQuality(wanted, PhoneHealth.current.value.state)
            if (quality == sending) return
            sending = quality
            source?.adaptOutputFormat(quality.width, quality.height, quality.fps)
        }

        private fun finish(state: String = "ended") {
            if (gone) return
            peers.remove(id)
            end(null, state)
        }

        fun end(reason: String?, state: String = "ended") {
            if (gone) return
            val change = mutableMapOf<String, Any>("state" to if (reason == null) state else "failed")
            if (reason != null) change["error"] = reason
            reference.update(change)
            dispose()
        }

        fun dispose() {
            if (gone) return
            gone = true
            main.removeCallbacks(giveUp)
            val video = source
            if (video != null) synchronized(lock) { sources = sources - video }
            if (counted) watching.value -= 1
            footage?.close()
            footage = null
            positions?.close()
            positions = null
            connection?.dispose()
            track?.dispose()
            video?.dispose()
            connection = null
        }
    }

    companion object {
        /** How many streams this phone is sending, shown on its screen. */
        val watching = MutableStateFlow(0)

        /** Null for a phone that isn't paired. */
        fun open(context: Context): LiveSender? = try {
            val backend = createBackend(context)
            if (!isDeviceUser(backend.auth.currentUser?.uid)) null
            else LiveSender(context.applicationContext, backend).also { it.connect() }
        } catch (e: IllegalStateException) {
            Log.w(TAG, "No server is configured", e)
            null
        }

        /** The reason to give viewers when recording stops. */
        fun reasonFor(health: HealthState) = if (health == HealthState.TooHot) "too_hot" else null
    }
}
