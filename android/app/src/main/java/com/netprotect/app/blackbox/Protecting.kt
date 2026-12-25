package com.netprotect.app.blackbox

import android.content.Context
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import com.google.firebase.Timestamp
import com.netprotect.app.Backend
import com.netprotect.app.createBackend
import com.netprotect.app.health.PhoneHealth
import com.netprotect.app.pairing.isDeviceUser
import com.netprotect.app.sensor.Cleaner
import com.netprotect.app.sensor.PhoneSensors
import com.netprotect.app.sensor.Sample
import com.netprotect.app.sensor.SensorSource
import com.netprotect.app.sensor.tilt
import kotlinx.coroutines.flow.MutableStateFlow
import java.nio.ByteBuffer
import java.util.Date
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.sqrt

private const val TAG = "BlackBox"
private const val NEW_SESSION_EVERY_MS = 24 * 3600_000L
/** Long enough to put the phone in place after pressing Start. */
private const val SETTLE_MS = 15_000L
private const val KEEP_KEY_MS = 9 * 24 * 3600_000L

/** Whether another phone is confirming that it has this camera's newest pieces. */
object BlackBoxStatus {
    val protectedBy = MutableStateFlow<String?>(null)
}

/**
 * The camera's side of the black box: cuts the recording's own encoded video into sealed
 * one-second pieces, keeps a copy on another phone, and watches for interference.
 */
class Protecting private constructor(private val context: Context, private val backend: Backend) {
    private val work = Executors.newSingleThreadExecutor()
    private val watching = HandlerThread("tamper").apply { start() }
    private val motion = Handler(watching.looper)
    private var me: Membership? = null
    private var peers: Peers? = null
    private var finder: Finder? = null
    @Volatile private var sender: Sender? = null
    @Volatile private var closed = false

    // Used only on the recorder's thread.
    private var session: Session? = null
    private var sessionSince = 0L
    private var sequence = 0L
    private var setup: VideoSetup? = null
    private val frames = mutableListOf<Frame>()
    private var pieceAtMs = 0L

    private val sense = TamperSense()
    private val sensors: SensorSource = sources(context)
    private val cleaner = Cleaner()
    private var resting: List<Double>? = null
    private var since = 0L
    private var alarmed = 0L
    /** The owner said "I'm moving this phone". Wall-clock milliseconds. */
    @Volatile var pausedUntilMs = 0L

    private fun start() = membership(context, backend) { found ->
        if (closed) return@membership
        me = found
        work.execute {
            try {
                val list = Peers(backend, found.household, found.device).also { peers = it }
                val identity = Identity()
                list.start(identity.fingerprint, 0)
                finder = finders(context)
                newSession()
            } catch (e: Exception) {
                Log.w(TAG, "The black box can't start", e)
            }
        }
        since = SystemClock.elapsedRealtime()
        sensors.start(motion, ::moved)
    }

    /** A new key, registered with the household before anything is sent. */
    private fun newSession() {
        val found = me ?: return
        val next = Session.create()
        val now = System.currentTimeMillis()
        backend.db.document("households/${found.household}/keys/${next.id}").set(
            mapOf(
                "version" to 1,
                "deviceId" to found.device,
                "key" to next.key.joinToString("") { "%02x".format(it) },
                "createdAt" to Timestamp(Date(now)),
                "expiresAt" to Timestamp(Date(now + KEEP_KEY_MS)),
            ),
        ).addOnSuccessListener {
            // Only now can the owner open what is sent, so only now does protection start.
            work.execute {
                if (closed) return@execute
                sender?.stop()
                sender = Sender(Identity(), peers!!, finder!!, next.id) { BlackBoxStatus.protectedBy.value = it }
                session = next
                sessionSince = SystemClock.elapsedRealtime()
            }
        }.addOnFailureListener { Log.w(TAG, "The server refused the key", it) }
    }

    /** The encoder's description of the video, on the recorder's thread. */
    fun format(format: MediaFormat, width: Int, height: Int, rotation: Int) {
        fun bytes(name: String) = format.getByteBuffer(name)!!.duplicate().let { ByteArray(it.remaining()).also(it::get) }
        frames.clear()
        setup = VideoSetup(width, height, rotation, bytes("csd-0"), bytes("csd-1"))
    }

    /** One encoded frame, on the recorder's thread. Nothing is encoded a second time. */
    fun frame(data: ByteBuffer, keyframe: Boolean, timeUs: Long) {
        val current = session ?: return
        val description = setup ?: return
        // A keyframe starts each second, so each piece plays by itself.
        if (keyframe && frames.isNotEmpty()) {
            sender?.offer(current.seal(++sequence, pieceAtMs, Piece(description, frames.toList())))
            frames.clear()
            if (SystemClock.elapsedRealtime() - sessionSince > NEW_SESSION_EVERY_MS) {
                sessionSince = SystemClock.elapsedRealtime()
                work.execute(::newSession)
            }
        }
        if (frames.isEmpty()) {
            if (!keyframe) return
            pieceAtMs = System.currentTimeMillis()
        }
        frames += Frame(timeUs, keyframe, ByteArray(data.remaining()).also { data.duplicate().get(it) })
    }

    private fun paused() = System.currentTimeMillis() < pausedUntilMs

    private fun moved(sample: Sample) {
        val strength = cleaner.strength(sample)
        val now = SystemClock.elapsedRealtime()
        if (paused() || now - since < SETTLE_MS) {
            resting = null
            return
        }
        val down = cleaner.down()
        val from = resting ?: down.also { resting = it }
        sense.motion(strength, tilt(from, down), now)?.let(::alarm)
        checkPower(now)
    }

    private var powerCheckedAt = 0L

    private fun checkPower(now: Long) {
        if (now - powerCheckedAt < 1_000) return
        powerCheckedAt = now
        val reading = PhoneHealth.current.value.reading ?: return
        synchronized(sense) { sense.power(reading.charging, reading.batteryPercent, now) }?.let(::alarm)
    }

    /** A small grey copy of the camera's picture. */
    fun picture(grey: ByteArray) {
        if (grey.isEmpty()) return
        var sum = 0.0
        var squares = 0.0
        for (value in grey) {
            val v = (value.toInt() and 0xFF).toDouble()
            sum += v
            squares += v * v
        }
        val mean = sum / grey.size
        val spread = sqrt((squares / grey.size - mean * mean).coerceAtLeast(0.0))
        val now = SystemClock.elapsedRealtime()
        if (paused() || now - since < SETTLE_MS) return
        synchronized(sense) { sense.picture(mean, spread, now) }?.let(::alarm)
    }

    private fun alarm(reason: Reason) {
        motion.post {
            val now = SystemClock.elapsedRealtime()
            if (closed || (alarmed != 0L && now - alarmed < 120_000)) return@post
            alarmed = now
            val link = sender
            if (link?.keeper != null) {
                link.alarm(reason)
            } else {
                // No phone has a copy, so at least the owner is told.
                val found = me ?: return@post
                val id = "evt_" + UUID.randomUUID().toString().replace("-", "")
                tamperEvent(backend, found, id, found.device, System.currentTimeMillis(), reason, quiet = false)
            }
        }
    }

    /** A normal Stop, told to the storing phone so that nobody is alerted. */
    fun close() {
        if (closed) return
        closed = true
        sensors.stop()
        watching.quitSafely()
        work.execute {
            sender?.stop()
            finder?.close()
            peers?.close()
            BlackBoxStatus.protectedBy.value = null
        }
        work.shutdown()
    }

    companion object {
        /** Tests replace these. */
        @Volatile var finders: (Context) -> Finder = { NsdFinder(it, search = true) }
        @Volatile var sources: (Context) -> SensorSource = ::PhoneSensors

        /** Null for a phone that isn't paired. */
        fun open(context: Context): Protecting? = try {
            val app = context.applicationContext
            val backend = createBackend(app)
            if (!isDeviceUser(backend.auth.currentUser?.uid)) null else Protecting(app, backend).also { it.start() }
        } catch (e: IllegalStateException) {
            Log.w(TAG, "No server is configured", e)
            null
        }
    }
}
