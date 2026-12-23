package com.netprotect.app.live

import android.content.Context
import android.util.Log
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.functions.FirebaseFunctionsException
import com.netprotect.app.Backend
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnection
import org.webrtc.SessionDescription
import java.io.File
import java.io.OutputStream
import java.nio.ByteBuffer

private const val TAG = "FootageSession"
private const val CONNECT_WITHIN_MS = 30_000L
private const val SILENT_FOR_MS = 20_000L
private const val LARGEST_BYTES = 30_000_000L

data class FootageView(
    val connecting: Boolean = true,
    val failure: String? = null,
    /** The stretches of time the camera still has. */
    val periods: List<Pair<Long, Long>> = emptyList(),
    /** How much of the asked-for video has arrived, from 0 to 1, or null when none is coming. */
    val progress: Float? = null,
    val message: String? = null,
    val video: File? = null,
    val videoFromMs: Long = 0,
)

/** The viewer's end of older footage from one camera. It uses the live view's checks. Main thread only. */
class FootageSession(
    private val context: Context,
    private val backend: Backend,
    private val householdId: String,
    private val deviceId: String,
) {
    val view = MutableStateFlow(FootageView())

    private val main = Rtc.main
    private var closed = false
    private var reference: DocumentReference? = null
    private var listener: ListenerRegistration? = null
    private var connection: PeerConnection? = null
    private var channel: DataChannel? = null
    private var latest: DocumentSnapshot? = null
    private val used = mutableSetOf<String>()
    private var output: OutputStream? = null
    private var partial: File? = null
    private var expected = 0L
    private var received = 0L
    private var count = 0
    private val tooSlow = Runnable { fail("Can't reach the camera.") }

    fun start() {
        main.postDelayed(tooSlow, CONNECT_WITHIN_MS)
        val request = mapOf("deviceId" to deviceId, "quality" to Quality.Single.wireName, "kind" to "recordings")
        backend.functions.getHttpsCallable("requestLiveView").call(request)
            .addOnSuccessListener { reply ->
                val id = (reply.getData() as Map<*, *>)["sessionId"] as String
                val document = backend.db.document("households/$householdId/sessions/$id")
                if (closed) {
                    document.update("state", "ended")
                    return@addOnSuccessListener
                }
                reference = document
                backend.functions.getHttpsCallable("relayAccess").call(mapOf("sessionId" to id))
                    .addOnCompleteListener { relay ->
                        if (closed) return@addOnCompleteListener
                        val servers = iceServers(if (relay.isSuccessful) relay.result.getData() else null)
                        listener = document.addSnapshotListener { record, _ ->
                            if (!closed && record != null && record.exists()) follow(record, servers)
                        }
                    }
            }
            .addOnFailureListener { failure ->
                Log.w(TAG, "Footage request failed", failure)
                val said = (failure as? FirebaseFunctionsException)?.takeIf {
                    it.code == FirebaseFunctionsException.Code.FAILED_PRECONDITION ||
                        it.code == FirebaseFunctionsException.Code.RESOURCE_EXHAUSTED
                }?.message
                fail(said ?: "Can't reach the camera.")
            }
    }

    /** Asks for the minute starting at [fromMs]. */
    fun get(fromMs: Long) {
        val open = channel?.takeIf { it.state() == DataChannel.State.OPEN } ?: return
        if (view.value.progress != null) return
        view.value = view.value.copy(progress = 0f, message = null, video = null)
        val text = JSONObject().put("get", fromMs).toString()
        open.send(DataChannel.Buffer(ByteBuffer.wrap(text.toByteArray()), false))
        expectMore()
    }

    fun close() {
        if (closed) return
        closed = true
        stop()
        view.value.video?.delete()
    }

    private fun follow(record: DocumentSnapshot, servers: List<PeerConnection.IceServer>) {
        latest = record
        val state = record.getString("state")
        if (state == "ended" || state == "failed") {
            fail("The camera stopped sharing.")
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
        runCatching { answer(offer, servers) }.onFailure { Log.w(TAG, "Could not answer", it); fail("Can't reach the camera.") }
    }

    private fun answer(offer: String, servers: List<PeerConnection.IceServer>) {
        val document = reference ?: return
        val peer = Rtc.connect(
            context,
            servers,
            onCandidate = { if (!closed) document.update("viewerCandidates", FieldValue.arrayUnion(it.toRecord())) },
            onState = { if (it == PeerConnection.PeerConnectionState.FAILED) fail("The connection was lost.") },
            onChannel = ::listen,
        )
        connection = peer
        val failed = { fail("Can't reach the camera.") }
        peer.setRemoteDescription(
            Rtc.observer(failed) {
                if (closed) return@observer
                latest?.let { follow(it, servers) }
                peer.createAnswer(
                    Rtc.observer(failed) { answer ->
                        if (closed) return@observer
                        peer.setLocalDescription(
                            Rtc.observer(failed) { if (!closed) document.update("answer", answer!!.description) },
                            answer,
                        )
                    },
                    MediaConstraints(),
                )
            },
            SessionDescription(SessionDescription.Type.OFFER, offer),
        )
    }

    /** Called on WebRTC's thread. Watching starts at once, so that no message is missed. */
    private fun listen(opened: DataChannel) {
        opened.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previous: Long) = Unit
            override fun onStateChange() = Unit
            override fun onMessage(buffer: DataChannel.Buffer) {
                val bytes = ByteArray(buffer.data.remaining()).also { buffer.data.get(it) }
                val binary = buffer.binary
                main.post { if (!closed) if (binary) add(bytes) else hear(String(bytes)) }
            }
        })
        main.post { channel = opened }
    }

    private fun hear(text: String) {
        val message = runCatching { JSONObject(text) }.getOrNull() ?: return
        when {
            message.has("periods") -> {
                main.removeCallbacks(tooSlow)
                val list = message.getJSONArray("periods")
                val periods = (0 until list.length()).map { list.getJSONArray(it).let { p -> p.getLong(0) to p.getLong(1) } }
                view.value = view.value.copy(connecting = false, periods = periods)
                reference?.update("state", "live")
            }
            message.has("missing") -> {
                endTransfer()
                view.value = view.value.copy(progress = null, message = "The camera no longer has that time.")
            }
            message.has("file") -> {
                expected = message.getLong("file")
                if (expected !in 1..LARGEST_BYTES) return fail("The camera sent something unexpected.")
                received = 0
                partial = File(context.cacheDir, "footage-view-${count++}-${System.nanoTime()}.mp4")
                output = partial!!.outputStream()
                view.value = view.value.copy(videoFromMs = message.getLong("from"))
                expectMore()
            }
            message.has("done") -> {
                val file = partial
                output?.close()
                output = null
                partial = null
                main.removeCallbacks(tooSlow)
                view.value = if (file != null && received == expected) {
                    view.value.copy(progress = null, video = file)
                } else {
                    file?.delete()
                    view.value.copy(progress = null, message = "The video didn't arrive complete. Try again.")
                }
            }
        }
    }

    private fun add(bytes: ByteArray) {
        val to = output ?: return
        received += bytes.size
        if (received > expected) return fail("The camera sent something unexpected.")
        to.write(bytes)
        view.value = view.value.copy(progress = received.toFloat() / expected)
        expectMore()
    }

    private fun expectMore() {
        main.removeCallbacks(tooSlow)
        main.postDelayed(tooSlow, SILENT_FOR_MS)
    }

    private fun endTransfer() {
        main.removeCallbacks(tooSlow)
        runCatching { output?.close() }
        output = null
        partial?.delete()
        partial = null
    }

    private fun fail(message: String) {
        if (closed || view.value.failure != null) return
        stop()
        view.value = view.value.copy(connecting = false, progress = null, failure = message)
    }

    /** Ends the session, which stops the camera sending. */
    private fun stop() {
        endTransfer()
        listener?.remove()
        listener = null
        reference?.update("state", "ended")
        reference = null
        channel?.unregisterObserver()
        channel = null
        connection?.dispose()
        connection = null
    }
}
