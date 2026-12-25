package com.netprotect.app.live

import android.content.Context
import android.util.Log
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.functions.FirebaseFunctionsException
import com.netprotect.app.Backend
import org.webrtc.DataChannel
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnection
import org.webrtc.SessionDescription
import java.nio.ByteBuffer

private const val TAG = "DataSession"
private const val CONNECT_WITHIN_MS = 30_000L

/**
 * The viewer's end of a session with one camera that carries data rather than video. It uses the
 * live view's checks. Main thread only.
 */
abstract class DataSession(
    private val context: Context,
    private val backend: Backend,
    private val householdId: String,
    private val deviceId: String,
    private val kind: String,
) {
    protected val main = Rtc.main
    protected var closed = false
        private set
    private var failed = false
    private var reference: DocumentReference? = null
    private var listener: ListenerRegistration? = null
    private var connection: PeerConnection? = null
    private var channel: DataChannel? = null
    private var latest: DocumentSnapshot? = null
    private val used = mutableSetOf<String>()
    protected val tooSlow = Runnable { fail("Can't reach the camera.") }

    /** A message from the camera. */
    protected abstract fun hear(text: String)
    protected open fun add(bytes: ByteArray) = Unit
    /** The channel can now be written to. */
    protected open fun opened() = Unit
    /** The session is over and [message] says why. */
    protected abstract fun failed(message: String)
    /** Anything a subclass was in the middle of. */
    protected open fun abandon() = Unit

    fun start() {
        main.postDelayed(tooSlow, CONNECT_WITHIN_MS)
        val request = mapOf("deviceId" to deviceId, "quality" to Quality.Single.wireName, "kind" to kind)
        backend.functions.getHttpsCallable("requestLiveView").call(request)
            .addOnSuccessListener { reply ->
                val id = (reply.getData() as Map<*, *>)["sessionId"] as String
                val document = backend.db.document("households/$householdId/sessions/$id")
                if (closed || failed) {
                    document.update("state", "ended")
                    return@addOnSuccessListener
                }
                reference = document
                backend.functions.getHttpsCallable("relayAccess").call(mapOf("sessionId" to id))
                    .addOnCompleteListener { relay ->
                        if (closed || failed) return@addOnCompleteListener
                        val servers = iceServers(if (relay.isSuccessful) relay.result.getData() else null)
                        listener = document.addSnapshotListener { record, _ ->
                            if (!closed && record != null && record.exists()) follow(record, servers)
                        }
                    }
            }
            .addOnFailureListener { failure ->
                Log.w(TAG, "The $kind request failed", failure)
                val said = (failure as? FirebaseFunctionsException)?.takeIf {
                    it.code == FirebaseFunctionsException.Code.FAILED_PRECONDITION ||
                        it.code == FirebaseFunctionsException.Code.RESOURCE_EXHAUSTED
                }?.message
                fail(said ?: "Can't reach the camera.")
            }
    }

    /** False while there is no open channel. */
    protected fun send(text: String): Boolean {
        val open = channel?.takeIf { it.state() == DataChannel.State.OPEN } ?: return false
        return open.send(DataChannel.Buffer(ByteBuffer.wrap(text.toByteArray()), false))
    }

    /** The camera has sent something that shows the session works. */
    protected fun working() {
        main.removeCallbacks(tooSlow)
        reference?.update("state", "live")
    }

    open fun close() {
        if (closed) return
        closed = true
        stop()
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
            // The channel may open after it is first announced.
            override fun onStateChange() {
                main.post { if (!closed && !failed && opened.state() == DataChannel.State.OPEN) opened() }
            }
            override fun onMessage(buffer: DataChannel.Buffer) {
                val bytes = ByteArray(buffer.data.remaining()).also { buffer.data.get(it) }
                val binary = buffer.binary
                main.post { if (!closed) if (binary) add(bytes) else hear(String(bytes)) }
            }
        })
        main.post {
            if (closed || failed) return@post
            channel = opened
            opened()
        }
    }

    protected fun fail(message: String) {
        if (closed || failed) return
        failed = true
        stop()
        failed(message)
    }

    /** Ends the session, which stops the camera sending. */
    private fun stop() {
        main.removeCallbacks(tooSlow)
        abandon()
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
