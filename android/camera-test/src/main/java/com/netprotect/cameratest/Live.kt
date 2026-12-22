package com.netprotect.cameratest

import android.content.Context
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.VideoFrame
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

const val PORT = 8765

/**
 * A WebRTC link between two test phones on the same Wi-Fi. The offer and answer travel over
 * a plain socket, with no encryption or sign-in. Acceptable for this test only.
 */
class Live(context: Context, val egl: EglBase) : AutoCloseable {
    private val factory: PeerConnectionFactory
    private var peer: PeerConnection? = null
    private var source: VideoSource? = null
    private var server: ServerSocket? = null
    @Volatile var fps = 0.0
        private set

    init {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(context.applicationContext).createInitializationOptions(),
        )
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
    }

    /** Camera side: waits for a viewer and offers it the video. */
    fun serve(onError: (Throwable) -> Unit) {
        val video = factory.createVideoSource(false).also { source = it }
        video.capturerObserver.onCapturerStarted(true)
        val listening = ServerSocket(PORT).also { server = it }
        thread(name = "signalling") {
            runCatching {
                while (!listening.isClosed) {
                    listening.accept().use { socket ->
                        peer?.dispose()
                        val gathered = CompletableFuture<Unit>()
                        val connection = connect(gathered) {}.also { peer = it }
                        connection.addTrack(factory.createVideoTrack("camera", video))
                        val offer = describe { connection.createOffer(it, MediaConstraints()) }
                        await { connection.setLocalDescription(it, offer) }
                        gathered.get(10, TimeUnit.SECONDS)
                        socket.send(connection.localDescription.description)
                        val answer = SessionDescription(SessionDescription.Type.ANSWER, socket.receive())
                        await { connection.setRemoteDescription(it, answer) }
                    }
                }
            }.onFailure { if (!listening.isClosed) onError(it) }
        }
    }

    /** Viewer side: connects to a camera phone and receives its video. */
    fun view(host: String, onTrack: (VideoTrack) -> Unit, onError: (Throwable) -> Unit) {
        thread(name = "signalling") {
            runCatching {
                Socket(host, PORT).use { socket ->
                    val gathered = CompletableFuture<Unit>()
                    val connection = connect(gathered, onTrack).also { peer = it }
                    val offer = SessionDescription(SessionDescription.Type.OFFER, socket.receive())
                    await { connection.setRemoteDescription(it, offer) }
                    val answer = describe { connection.createAnswer(it, MediaConstraints()) }
                    await { connection.setLocalDescription(it, answer) }
                    gathered.get(10, TimeUnit.SECONDS)
                    socket.send(connection.localDescription.description)
                }
            }.onFailure(onError)
        }
    }

    fun push(frame: VideoFrame) {
        source?.capturerObserver?.onFrameCaptured(frame)
    }

    fun updateStats() {
        peer?.getStats { report ->
            fps = report.statsMap.values
                .filter { it.type == "outbound-rtp" }
                .mapNotNull { (it.members["framesPerSecond"] as? Number)?.toDouble() }
                .firstOrNull() ?: 0.0
        }
    }

    private fun connect(gathered: CompletableFuture<Unit>, onTrack: (VideoTrack) -> Unit): PeerConnection {
        val config = PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        }
        return factory.createPeerConnection(config, object : PeerConnection.Observer {
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {
                if (state == PeerConnection.IceGatheringState.COMPLETE) gathered.complete(Unit)
            }
            override fun onTrack(transceiver: org.webrtc.RtpTransceiver) {
                (transceiver.receiver.track() as? VideoTrack)?.let(onTrack)
            }
            override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) = Unit
            override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
            override fun onIceCandidate(candidate: IceCandidate) = Unit
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
            override fun onAddStream(stream: MediaStream) = Unit
            override fun onRemoveStream(stream: MediaStream) = Unit
            override fun onDataChannel(channel: DataChannel) = Unit
            override fun onRenegotiationNeeded() = Unit
        })!!
    }

    override fun close() {
        server?.close()
        peer?.dispose()
        source?.dispose()
        factory.dispose()
    }
}

private fun Socket.send(text: String) {
    val bytes = text.toByteArray()
    DataOutputStream(getOutputStream()).apply {
        writeInt(bytes.size)
        write(bytes)
        flush()
    }
}

private fun Socket.receive(): String {
    val input = DataInputStream(getInputStream())
    val size = input.readInt()
    require(size in 1..100_000) { "Unexpected message size $size" }
    return ByteArray(size).also(input::readFully).decodeToString()
}

private open class Observer(private val result: CompletableFuture<SessionDescription?>) : SdpObserver {
    override fun onCreateSuccess(description: SessionDescription) { result.complete(description) }
    override fun onSetSuccess() { result.complete(null) }
    override fun onCreateFailure(error: String) { result.completeExceptionally(IllegalStateException(error)) }
    override fun onSetFailure(error: String) { result.completeExceptionally(IllegalStateException(error)) }
}

private fun describe(call: (SdpObserver) -> Unit): SessionDescription =
    CompletableFuture<SessionDescription?>().also { call(Observer(it)) }.get(10, TimeUnit.SECONDS)!!

private fun await(call: (SdpObserver) -> Unit) {
    CompletableFuture<SessionDescription?>().also { call(Observer(it)) }.get(10, TimeUnit.SECONDS)
}
