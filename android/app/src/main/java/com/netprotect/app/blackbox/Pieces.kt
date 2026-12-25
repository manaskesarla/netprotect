/** One-second pieces of video and how they are sealed, free of Android so they can be tested on a computer. */
package com.netprotect.app.blackbox

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

const val PIECE_MS = 1_000L
const val BUFFER_MS = 30_000L
const val METHOD = "AES-256-GCM"

/** What a player needs before the first frame. The same for every piece of a session. */
class VideoSetup(val width: Int, val height: Int, val rotation: Int, val csd0: ByteArray, val csd1: ByteArray)

class Frame(val timeUs: Long, val keyframe: Boolean, val data: ByteArray)

/** About a second of video, starting on a keyframe, so that it plays without the pieces before. */
class Piece(val setup: VideoSetup, val frames: List<Frame>)

/** A piece only the owner and the camera can open. [sequence] never repeats within a session. */
class Sealed(val sequence: Long, val atMs: Long, val bytes: ByteArray)

private const val MAX_BYTES = 4_000_000

private fun DataOutputStream.writeBlock(bytes: ByteArray) {
    writeInt(bytes.size)
    write(bytes)
}

fun DataInputStream.readBlock(limit: Int = MAX_BYTES): ByteArray {
    val size = readInt()
    if (size < 0 || size > limit) throw IOException("Unreasonable size $size")
    return ByteArray(size).also(::readFully)
}

fun DataOutputStream.writeSealed(piece: Sealed) {
    writeLong(piece.sequence)
    writeLong(piece.atMs)
    writeBlock(piece.bytes)
}

fun DataInputStream.readSealed() = Sealed(readLong(), readLong(), readBlock())

private fun encode(piece: Piece): ByteArray {
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).run {
        writeInt(piece.setup.width)
        writeInt(piece.setup.height)
        writeInt(piece.setup.rotation)
        writeBlock(piece.setup.csd0)
        writeBlock(piece.setup.csd1)
        writeInt(piece.frames.size)
        piece.frames.forEach {
            writeLong(it.timeUs)
            writeBoolean(it.keyframe)
            writeBlock(it.data)
        }
    }
    return bytes.toByteArray()
}

private fun decode(bytes: ByteArray): Piece {
    val input = DataInputStream(ByteArrayInputStream(bytes))
    val setup = VideoSetup(input.readInt(), input.readInt(), input.readInt(), input.readBlock(), input.readBlock())
    val count = input.readInt()
    if (count < 0 || count > 200) throw IOException("Unreasonable piece")
    return Piece(setup, List(count) { Frame(input.readLong(), input.readBoolean(), input.readBlock()) })
}

/** A new session has a new random key, and the sequence number is the nonce, so no pair is used twice. */
class Session(val id: String, val key: ByteArray) {
    fun seal(sequence: Long, atMs: Long, piece: Piece) =
        Sealed(sequence, atMs, cipher(Cipher.ENCRYPT_MODE, sequence).doFinal(encode(piece)))

    /** Throws if a byte was changed, or the piece belongs to another session or place in it. */
    fun open(sealed: Sealed): Piece = decode(cipher(Cipher.DECRYPT_MODE, sealed.sequence).doFinal(sealed.bytes))

    private fun cipher(mode: Int, sequence: Long) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        val nonce = ByteArray(12) { i -> if (i < 4) 0 else (sequence ushr (8 * (11 - i))).toByte() }
        init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        updateAAD("$id|$sequence".toByteArray())
    }

    companion object {
        fun create(): Session {
            val random = SecureRandom()
            val id = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }
            return Session("bb_$id", ByteArray(32).also(random::nextBytes))
        }
    }
}

/** The newest 30 seconds. */
class Rolling(private val keepMs: Long = BUFFER_MS) {
    private val pieces = ArrayDeque<Sealed>()

    @Synchronized
    fun add(piece: Sealed) {
        // Old or repeated sequence numbers are ignored, so nothing can be played in again.
        if (pieces.lastOrNull()?.let { piece.sequence <= it.sequence } == true) return
        pieces.addLast(piece)
        while (piece.atMs - pieces.first().atMs >= keepMs) pieces.removeFirst()
    }

    @Synchronized
    fun copy(): List<Sealed> = pieces.toList()

    @Synchronized
    fun clear() = pieces.clear()
}

private const val MAGIC = 0x4E504242 // "NPBB"

/** The locked copy as one file, still sealed. */
fun pack(sessionId: String, pieces: List<Sealed>): ByteArray {
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).run {
        writeInt(MAGIC)
        writeUTF(sessionId)
        writeInt(pieces.size)
        pieces.forEach { writeSealed(it) }
    }
    return bytes.toByteArray()
}

fun unpack(bytes: ByteArray): Pair<String, List<Sealed>> {
    val input = DataInputStream(ByteArrayInputStream(bytes))
    if (input.readInt() != MAGIC) throw IOException("Not a saved video")
    val sessionId = input.readUTF()
    val count = input.readInt()
    if (count < 0 || count > 120) throw IOException("Unreasonable file")
    val pieces = List(count) { input.readSealed() }
    if (pieces.zipWithNext().any { (a, b) -> b.sequence <= a.sequence }) throw IOException("The pieces are out of order")
    return sessionId to pieces
}
