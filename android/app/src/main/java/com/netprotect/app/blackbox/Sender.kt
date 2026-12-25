package com.netprotect.app.blackbox

import android.os.SystemClock
import android.util.Log
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocket

private const val TAG = "Sender"
/** On a slow network the oldest unsent pieces are dropped first. */
private const val WAITING = 5
private const val TIMEOUT_MS = 3_000

/**
 * The camera's side: keeps one connection to the fittest phone that will take its pieces, and
 * moves to the next when that one stops answering.
 */
class Sender(
    private val identity: Identity,
    private val peers: Peers,
    private val finder: Finder,
    private val sessionId: String,
    /** Told the storing phone's ID, or null while nothing is being confirmed. */
    private val protection: (String?) -> Unit,
) {
    private class Message(val kind: Int, val piece: Sealed? = null, val text: String = "")

    private val queue = LinkedBlockingDeque<Message>()
    @Volatile private var running = true
    @Volatile private var socket: SSLSocket? = null
    @Volatile private var confirmedAt = 0L
    /** The phone that has our pieces now, if it is answering. */
    @Volatile var keeper: String? = null
        private set
    private var next = 0

    private val thread = Thread(::run, "blackbox-send").apply { start() }

    fun offer(piece: Sealed) {
        queue.addLast(Message(PIECE, piece))
        while (queue.count { it.kind == PIECE } > WAITING) queue.firstOrNull { it.kind == PIECE }?.let(queue::remove)
    }

    fun alarm(reason: Reason) = queue.addFirst(Message(ALARM, text = reason.wireName))

    /** A normal Stop: the other phone is told, so that it raises no alarm. */
    fun stop() {
        queue.addFirst(Message(STOP))
        running = false
        thread.join(TIMEOUT_MS.toLong())
        socket?.close()
    }

    private fun run() {
        while (running) {
            val connected = connect()
            if (connected == null) {
                pause()
                continue
            }
            try {
                connected.use(::serve)
            } catch (e: Exception) {
                if (running) Log.w(TAG, "Lost the storing phone", e)
            }
            report(null)
            socket = null
            next++
        }
    }

    private fun pause() = runCatching { Thread.sleep(1_000) }

    /** The fittest phone first, then the backups in turn. */
    private fun connect(): SSLSocket? {
        val candidates = finder.found().mapNotNull { (id, address) -> peers.byId(id)?.let { it to address } }
            .sortedWith(compareByDescending<Pair<Peer, *>> { it.first.score }.thenBy { it.first.deviceId })
        if (candidates.isEmpty()) return null
        val (peer, address) = candidates[next % candidates.size]
        return try {
            identity.connect(address, peer.fingerprint, TIMEOUT_MS).also {
                socket = it
                keeperId = peer.deviceId
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not reach ${peer.deviceId}", e)
            next++
            null
        }
    }

    private var keeperId = ""

    private fun report(value: String?) {
        if (keeper == value) return
        keeper = value
        protection(value)
    }

    private fun serve(connected: SSLSocket) {
        val out = DataOutputStream(connected.outputStream.buffered())
        val input = DataInputStream(connected.inputStream.buffered())
        fun send(message: Message) {
            out.writeByte(message.kind)
            when (message.kind) {
                HELLO -> out.writeUTF(message.text)
                PIECE -> out.writeSealed(message.piece!!)
                ALARM -> out.writeUTF(message.text)
            }
            out.flush()
            // Waits for the answer, so "protected" means the other phone really has it.
            input.readLong()
            confirmedAt = SystemClock.elapsedRealtime()
        }
        send(Message(HELLO, text = sessionId))
        while (running) {
            val message = queue.pollFirst(1, TimeUnit.SECONDS)
            send(message ?: Message(PING))
            if (message?.kind == PIECE) report(keeperId)
        }
        // What was asked for just before stopping still goes.
        queue.firstOrNull { it.kind == STOP }?.let(::send)
    }
}
