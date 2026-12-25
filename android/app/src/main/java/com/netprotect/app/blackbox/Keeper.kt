package com.netprotect.app.blackbox

import android.os.SystemClock
import android.util.Log
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocket

private const val TAG = "Keeper"
private const val SILENT_SOCKET_MS = 10_000
/** Cameras that fall silent this close together point to the network, not a burglar. */
private const val TOGETHER_MS = 3_000L

/** A locked copy that must reach the cloud. [reason] is null when nobody should be alerted. */
class Saved(val cameraId: String, val sessionId: String, val file: File, val pieces: List<Sealed>, val reason: Reason?)

/**
 * The storing phone's side: takes sealed pieces from the household's cameras and keeps the newest
 * 30 seconds of each. It never has a key.
 */
class Keeper(
    private val identity: Identity,
    private val peers: Peers,
    private val finder: Finder,
    private val deviceId: String,
    private val folder: File,
    private val hasNetwork: () -> Boolean,
    private val save: (Saved) -> Unit,
    private val now: () -> Long = SystemClock::elapsedRealtime,
) {
    private class Camera(val sessionId: String, val watch: CameraWatch) {
        val buffer = Rolling()
        var socket: SSLSocket? = null
        var heardAt = 0L
    }

    private val cameras = mutableMapOf<String, Camera>()
    private val server = identity.listen { peers.byFingerprint(it) != null }
    val port: Int get() = server.localPort
    private val clock = Executors.newSingleThreadScheduledExecutor()
    private val connections = Executors.newCachedThreadPool()
    @Volatile private var closed = false

    fun start() {
        folder.mkdirs()
        finder.announce(deviceId, port)
        connections.execute {
            while (!closed) {
                val socket = try {
                    server.accept() as SSLSocket
                } catch (e: Exception) {
                    if (!closed) Log.w(TAG, "Can't accept connections", e)
                    break
                }
                connections.execute { serve(socket) }
            }
        }
        clock.scheduleWithFixedDelay(::tick, 1, 1, TimeUnit.SECONDS)
    }

    private fun serve(socket: SSLSocket) {
        try {
            socket.use {
                it.soTimeout = SILENT_SOCKET_MS
                it.startHandshake()
                // The certificate says which camera this is, not anything it sends.
                val id = peers.byFingerprint(it.peer())?.deviceId ?: return
                val input = DataInputStream(it.inputStream.buffered())
                val out = DataOutputStream(it.outputStream.buffered())
                var camera: Camera? = null
                var last = 0L
                while (!closed) {
                    val kind = input.read()
                    if (kind < 0) return
                    synchronized(this) {
                        if (kind == HELLO) {
                            camera = join(id, input.readUTF(), it)
                        }
                        val current = camera ?: return
                        current.heardAt = now()
                        current.watch.heard(current.heardAt)
                        when (kind) {
                            PIECE -> input.readSealed().let { piece ->
                                current.buffer.add(piece)
                                last = piece.sequence
                            }
                            STOP -> stopped(id, current)
                            ALARM -> {
                                val name = input.readUTF()
                                val reason = Reason.entries.firstOrNull { r -> r.wireName == name } ?: Reason.Moved
                                act(id, current, current.watch.alarm(reason, now()))
                            }
                        }
                    }
                    out.writeLong(last)
                    out.flush()
                }
            }
        } catch (e: Exception) {
            if (!closed) Log.w(TAG, "A camera's connection ended", e)
        }
    }

    private fun join(id: String, sessionId: String, socket: SSLSocket): Camera {
        require(sessionId.matches(Regex("bb_[0-9a-f]{32}"))) { "Unknown session" }
        val old = cameras[id]
        val camera = if (old != null && old.sessionId == sessionId && !old.watch.finished) {
            old
        } else {
            Camera(sessionId, CameraWatch(now())).also { cameras[id] = it }
        }
        camera.socket = socket
        return camera
    }

    private fun stopped(id: String, camera: Camera) {
        camera.watch.stopped()
        camera.buffer.clear()
        held(id).delete()
    }

    private fun held(id: String) = File(folder, "held_$id")

    @Synchronized
    private fun tick() {
        val time = now()
        val quiet = cameras.values.filter { !it.watch.finished && time - it.heardAt >= LOCK_AFTER_MS }
        val together = quiet.size >= 2 && quiet.maxOf { it.heardAt } - quiet.minOf { it.heardAt } <= TOGETHER_MS
        val failed = together || !hasNetwork()
        cameras.forEach { (id, camera) ->
            try {
                act(id, camera, camera.watch.tick(time, failed))
            } catch (e: Exception) {
                Log.w(TAG, "Could not act for a camera", e)
            }
        }
    }

    private fun act(id: String, camera: Camera, actions: List<Action>) {
        for (action in actions) {
            when (action) {
                Action.Lock -> held(id).writeBytes(pack(camera.sessionId, camera.buffer.copy()))
                Action.Forget -> held(id).delete()
                is Action.Save -> {
                    val pieces = camera.buffer.copy()
                    if (pieces.isEmpty()) continue
                    val file = File(folder, "${clipIdFor(camera.sessionId, pieces)}.bin")
                    if (file.exists()) continue
                    file.writeBytes(pack(camera.sessionId, pieces))
                    save(Saved(id, camera.sessionId, file, pieces, action.reason))
                }
            }
        }
    }

    fun close() {
        closed = true
        finder.close()
        runCatching { server.close() }
        synchronized(this) { cameras.values.forEach { runCatching { it.socket?.close() } } }
        clock.shutdownNow()
        connections.shutdown()
    }
}

/** The same for the same copy, so it is uploaded once. */
fun clipIdFor(sessionId: String, pieces: List<Sealed>) = "clip_${sessionId}_${pieces.last().sequence}"
