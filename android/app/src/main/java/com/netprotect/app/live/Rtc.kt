package com.netprotect.app.live

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.netprotect.app.BuildConfig
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.VideoTrack

/** The parts of WebRTC that the camera and the viewer share. Video is encrypted by WebRTC itself. */
object Rtc {
    val main = Handler(Looper.getMainLooper())
    val egl: EglBase by lazy { EglBase.create() }
    private var factory: PeerConnectionFactory? = null

    @Synchronized
    fun factory(context: Context): PeerConnectionFactory = factory ?: run {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(context.applicationContext).createInitializationOptions(),
        )
        PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
            .also { factory = it }
    }

    /** Callbacks arrive on the main thread. A direct route is preferred; the relay is the fallback. */
    fun connect(
        context: Context,
        servers: List<PeerConnection.IceServer>,
        onCandidate: (IceCandidate) -> Unit,
        onState: (PeerConnection.PeerConnectionState) -> Unit,
        onTrack: (VideoTrack) -> Unit = {},
        /** Called on WebRTC's own thread, so that no message is missed. */
        onChannel: (DataChannel) -> Unit = {},
    ): PeerConnection {
        val config = PeerConnection.RTCConfiguration(servers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            // Set only in test builds, to check that the relay works.
            if (BuildConfig.RELAY_ONLY) iceTransportsType = PeerConnection.IceTransportsType.RELAY
        }
        return factory(context).createPeerConnection(config, object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate) {
                main.post { onCandidate(candidate) }
            }
            override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) {
                main.post { onState(newState) }
            }
            override fun onTrack(transceiver: RtpTransceiver) {
                val track = transceiver.receiver.track() as? VideoTrack ?: return
                main.post { onTrack(track) }
            }
            override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) = Unit
            override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
            override fun onAddStream(stream: MediaStream) = Unit
            override fun onRemoveStream(stream: MediaStream) = Unit
            override fun onDataChannel(channel: DataChannel) = onChannel(channel)
            override fun onRenegotiationNeeded() = Unit
        }) ?: error("WebRTC could not create a connection")
    }

    /** Runs [done] on the main thread with the new description, or null after a change is applied. */
    fun observer(onError: () -> Unit, done: (SessionDescription?) -> Unit) = object : SdpObserver {
        override fun onCreateSuccess(description: SessionDescription) { main.post { done(description) } }
        override fun onSetSuccess() { main.post { done(null) } }
        override fun onCreateFailure(error: String) { main.post(onError) }
        override fun onSetFailure(error: String) { main.post(onError) }
    }
}

/** The relay servers as the server function sends them. */
fun iceServers(reply: Any?): List<PeerConnection.IceServer> =
    ((reply as? Map<*, *>)?.get("iceServers") as? List<*>).orEmpty().mapNotNull { entry ->
        val server = entry as? Map<*, *> ?: return@mapNotNull null
        val urls = when (val value = server["urls"]) {
            is String -> listOf(value)
            is List<*> -> value.filterIsInstance<String>()
            else -> emptyList()
        }
        if (urls.isEmpty()) return@mapNotNull null
        PeerConnection.IceServer.builder(urls)
            .setUsername(server["username"] as? String ?: "")
            .setPassword(server["credential"] as? String ?: "")
            .createIceServer()
    }

fun IceCandidate.toRecord() = mapOf("mid" to sdpMid, "line" to sdpMLineIndex, "sdp" to sdp)

/** Candidates in a session record that haven't been used yet. */
fun newCandidates(records: Any?, used: MutableSet<String>): List<IceCandidate> =
    (records as? List<*>).orEmpty().mapNotNull { entry ->
        val record = entry as? Map<*, *> ?: return@mapNotNull null
        val sdp = record["sdp"] as? String ?: return@mapNotNull null
        if (!used.add(sdp)) return@mapNotNull null
        IceCandidate(record["mid"] as? String, (record["line"] as? Number)?.toInt() ?: 0, sdp)
    }
