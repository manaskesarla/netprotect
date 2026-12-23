package com.netprotect.app.live

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.functions.FirebaseFunctionsException
import com.netprotect.app.Backend
import kotlinx.coroutines.flow.MutableStateFlow
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnection
import org.webrtc.SessionDescription
import org.webrtc.VideoSink
import org.webrtc.VideoTrack

private const val TAG = "LiveSession"

enum class LiveState { Connecting, Live, Reconnecting, Failed }

data class LiveView(
    val state: LiveState = LiveState.Connecting,
    val message: String? = null,
    val relayed: Boolean? = null,
    val fps: Int? = null,
)

/**
 * The viewer's end of one camera's live view. It says "live" only while new frames are arriving,
 * and retries a lost connection a few times before asking the user. Main thread only.
 */
class LiveSession(
    private val context: Context,
    private val backend: Backend,
    private val householdId: String,
    private val deviceId: String,
    private val quality: Quality,
) {
    val view = MutableStateFlow(LiveView())

    /** Where the picture is drawn. */
    @Volatile var screen: VideoSink? = null
    @Volatile var frames = 0
        private set
    @Volatile private var lastFrameAt = 0L

    private val sink = VideoSink { frame ->
        lastFrameAt = SystemClock.elapsedRealtime()
        frames++
        screen?.onFrame(frame)
    }

    private val main = Rtc.main
    private var closed = true
    /** Goes up with every attempt, so late replies to an abandoned one are ignored. */
    private var attempt = 0
    private var retries = 0
    private var startedAt = 0L
    private var reference: DocumentReference? = null
    private var listener: ListenerRegistration? = null
    private var connection: PeerConnection? = null
    private var track: VideoTrack? = null
    private var servers = emptyList<PeerConnection.IceServer>()
    private var latest: DocumentSnapshot? = null
    private val used = mutableSetOf<String>()
    private var markedLive = false
    private var waiting: Runnable? = null

    private val tick = object : Runnable {
        override fun run() {
            check()
            main.postDelayed(this, 1_000)
        }
    }

    fun start() {
        if (!closed) return
        closed = false
        retry()
        tick.run()
    }

    /** Also the "Try again" button. */
    fun retry() {
        retries = 0
        view.value = LiveView()
        connect()
    }

    fun close() {
        if (closed) return
        closed = true
        main.removeCallbacks(tick)
        drop()
    }

    private fun connect() {
        drop()
        val mine = ++attempt
        startedAt = SystemClock.elapsedRealtime()
        val request = mapOf("deviceId" to deviceId, "quality" to quality.wireName)
        backend.functions.getHttpsCallable("requestLiveView").call(request)
            .addOnSuccessListener { reply ->
                val id = (reply.getData() as Map<*, *>)["sessionId"] as String
                val document = backend.db.document("households/$householdId/sessions/$id")
                // The screen closed while the server was answering.
                if (mine != attempt) {
                    document.update("state", "ended")
                    return@addOnSuccessListener
                }
                reference = document
                backend.functions.getHttpsCallable("relayAccess").call(mapOf("sessionId" to id))
                    .addOnCompleteListener { relay ->
                        if (mine != attempt) return@addOnCompleteListener
                        servers = iceServers(if (relay.isSuccessful) relay.result.getData() else null)
                        listener = document.addSnapshotListener { record, _ ->
                            if (mine == attempt && record != null && record.exists()) follow(record)
                        }
                    }
            }
            .addOnFailureListener { failure ->
                if (mine != attempt) return@addOnFailureListener
                val refused = (failure as? FirebaseFunctionsException)?.code in setOf(
                    FirebaseFunctionsException.Code.FAILED_PRECONDITION,
                    FirebaseFunctionsException.Code.RESOURCE_EXHAUSTED,
                    FirebaseFunctionsException.Code.NOT_FOUND,
                    FirebaseFunctionsException.Code.PERMISSION_DENIED,
                )
                Log.w(TAG, "Live view request failed", failure)
                if (refused) giveUp(failure.message ?: "Can't watch this camera.") else lost()
            }
    }

    private fun follow(record: DocumentSnapshot) {
        latest = record
        val state = record.getString("state")
        if (state == "ended" || state == "failed") {
            if (record.getString("error") == "too_hot") giveUp("That phone is too hot.") else lost()
            return
        }
        val peer = connection
        if (peer != null) {
            if (peer.remoteDescription != null) {
                newCandidates(record.get("cameraCandidates"), used).forEach { peer.addIceCandidate(it) }
            }
            return
        }
        val offer = record.getString("offer") ?: return
        runCatching { answer(offer) }.onFailure { Log.w(TAG, "Could not answer", it); lost() }
    }

    private fun answer(offer: String) {
        val mine = attempt
        val document = reference ?: return
        val peer = Rtc.connect(
            context,
            servers,
            onCandidate = {
                if (mine == attempt) document.update("viewerCandidates", FieldValue.arrayUnion(it.toRecord()))
            },
            onState = { if (mine == attempt && it == PeerConnection.PeerConnectionState.FAILED) lost() },
            onTrack = {
                if (mine == attempt) {
                    track = it
                    it.addSink(sink)
                }
            },
        )
        connection = peer
        val failed = { if (mine == attempt) lost() }
        peer.setRemoteDescription(
            Rtc.observer(failed) {
                if (mine != attempt) return@observer
                latest?.let(::follow)
                peer.createAnswer(
                    Rtc.observer(failed) { answer ->
                        if (mine != attempt) return@observer
                        peer.setLocalDescription(
                            Rtc.observer(failed) {
                                if (mine == attempt) document.update("answer", answer!!.description)
                            },
                            answer,
                        )
                    },
                    MediaConstraints(),
                )
            },
            SessionDescription(SessionDescription.Type.OFFER, offer),
        )
    }

    private fun check() {
        if (waiting != null || view.value.state == LiveState.Failed) return
        val now = SystemClock.elapsedRealtime()
        val frameAt = lastFrameAt
        if (isFresh(frameAt, now)) {
            retries = 0
            view.value = view.value.copy(state = LiveState.Live, message = null)
            if (!markedLive) {
                markedLive = true
                reference?.update("state", "live")
            }
            readStats()
        } else {
            if (view.value.state == LiveState.Live) view.value = view.value.copy(state = LiveState.Reconnecting)
            val silentSince = if (frameAt > 0) frameAt + LOST_MS else startedAt + CONNECT_TIMEOUT_MS
            if (now > silentSince) lost()
        }
    }

    /** How the connection was made, and how smooth it is. No pictures are recorded. */
    private fun readStats() {
        val mine = attempt
        connection?.getStats { report ->
            val all = report.statsMap
            val pair = all.values.firstOrNull {
                it.type == "candidate-pair" && it.members["state"] == "succeeded" && it.members["nominated"] == true
            }
            val relayed = pair?.let { found ->
                listOf("localCandidateId", "remoteCandidateId")
                    .any { all[found.members[it]]?.members?.get("candidateType") == "relay" }
            }
            val fps = all.values.filter { it.type == "inbound-rtp" }
                .firstNotNullOfOrNull { (it.members["framesPerSecond"] as? Number)?.toInt() }
            main.post {
                if (mine != attempt) return@post
                if (relayed != null && view.value.relayed == null) {
                    reference?.update("path", if (relayed) "relay" else "direct")
                }
                view.value = view.value.copy(relayed = relayed ?: view.value.relayed, fps = fps)
            }
        }
    }

    /** Tries again after 1, 2, 4 and 8 seconds, then leaves it to the user. */
    private fun lost() {
        if (closed) return
        drop()
        attempt++
        val delay = retryDelayMs(retries++)
        if (delay == null) {
            giveUp("Can't reach the camera.")
            return
        }
        view.value = view.value.copy(state = LiveState.Reconnecting)
        waiting = Runnable { waiting = null; connect() }.also { main.postDelayed(it, delay) }
    }

    private fun giveUp(message: String) {
        drop()
        attempt++
        view.value = LiveView(LiveState.Failed, message)
    }

    /** Ends the current session, which stops the camera sending. */
    private fun drop() {
        attempt++
        waiting?.let(main::removeCallbacks)
        waiting = null
        listener?.remove()
        listener = null
        reference?.update("state", "ended")
        reference = null
        latest = null
        used.clear()
        runCatching { track?.removeSink(sink) }
        track = null
        connection?.dispose()
        connection = null
        lastFrameAt = 0
        markedLive = false
    }
}
