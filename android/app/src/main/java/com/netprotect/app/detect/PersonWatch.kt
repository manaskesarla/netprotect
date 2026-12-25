package com.netprotect.app.detect

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageProxy
import com.google.firebase.Timestamp
import com.netprotect.app.Backend
import com.netprotect.app.createBackend
import com.netprotect.app.health.HealthState
import com.netprotect.app.health.PhoneHealth
import com.netprotect.app.pairing.isDeviceUser
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Date
import java.util.UUID
import java.util.concurrent.Executors

private const val TAG = "PersonWatch"
private const val FAILURES_BEFORE_PAUSE = 3
private const val TRACK_KEPT_MS = 7 * 24 * 60 * 60 * 1000L

enum class Detection(val wireName: String) { Off("off"), On("on"), Paused("paused") }

/**
 * Looks for people in the frames of a recording, paired phone and saves a person event for each
 * visit. The model runs on its own thread and frames are skipped while it is busy, so it never
 * holds up the camera or the recording.
 */
class PersonWatch private constructor(private val context: Context, private val events: PersonEvents) {
    @Volatile var sensitivity = Sensitivity.Normal

    /** Told about each visit, after its event is saved. */
    @Volatile var onVisit: (Change) -> Unit = {}

    private val worker = Executors.newSingleThreadExecutor()
    private val schedule = CheckSchedule()
    private val tracker = VisitTracker { "evt_" + UUID.randomUUID().toString().replace("-", "") }
    @Volatile private var finder: PeopleFinder? = null
    @Volatile private var busy = false
    @Volatile private var interested = false
    @Volatile private var closed = false
    private var failures = 0
    private var track: Track? = null
    private var looked = 0L

    private fun load() = worker.execute {
        try {
            finder = loader(context)
            current.value = Detection.On
        } catch (e: Throwable) {
            // Includes a phone whose processor the model's library doesn't support.
            Log.w(TAG, "Person detection can't start", e)
            current.value = Detection.Paused
        }
    }

    /** Called for every camera frame, on the camera's thread. The caller closes the image. */
    fun frame(image: ImageProxy) {
        if (closed || finder == null) return
        val now = SystemClock.elapsedRealtime()
        val slow = PhoneHealth.current.value.state >= HealthState.Hot
        val wanted = Sightings.listeners.isNotEmpty() && now - looked >= Sightings.EVERY_MS
        if (!(schedule.due(now, { greyFrame(image) }, sensitivity, interested, slow) || wanted) || busy) return
        looked = now
        busy = true
        schedule.checked(now)
        val picture = runCatching { image.toBitmap() }.getOrNull()
        val rotation = image.imageInfo.rotationDegrees
        // Wall-clock time for the event; the camera frame was taken just now.
        val at = System.currentTimeMillis()
        worker.execute { check(picture, rotation, at) }
    }

    private fun check(picture: Bitmap?, rotation: Int, atMs: Long) {
        try {
            val model = finder ?: return
            val upright = turn(checkNotNull(picture) { "The frame could not be read" }, rotation)
            val found = model.find(upright).filter { it.score >= sensitivity.confidence }
            Sightings.listeners.forEach { it(Sight(atMs, found, upright)) }
            val change = tracker.add(atMs, found.maxOfOrNull { it.score })
            if (change is Change.Started) track = Track(change.visit.startedAtMs)
            track?.add(atMs, found, upright.width, upright.height)
            change?.let(::report)
            interested = tracker.interested
            failures = 0
            current.value = Detection.On
        } catch (e: Exception) {
            Log.w(TAG, "Person check failed", e)
            if (++failures >= FAILURES_BEFORE_PAUSE) current.value = Detection.Paused
        } finally {
            busy = false
        }
    }

    private fun report(change: Change) {
        if (change is Change.Ended) {
            track?.takeUnless { it.isEmpty }?.let { events.saveTrack(change.visit, it) }
            track = null
        }
        events.save(change)
        onVisit(change)
    }

    /** The camera can't give frames for detection while it records. */
    fun unavailable() = worker.execute {
        finder?.close()
        finder = null
        current.value = Detection.Paused
    }

    /** [then] runs once a visit still going on has been reported as ended. */
    fun close(then: () -> Unit = {}) {
        if (closed) return
        closed = true
        worker.execute {
            tracker.finish()?.let(::report)
            then()
            finder?.close()
            finder = null
            current.value = Detection.Off
        }
        worker.shutdown()
    }

    companion object {
        val current = MutableStateFlow(Detection.Off)

        /** Tests replace the model here. */
        @Volatile var loader: (Context) -> PeopleFinder = ::PersonModel

        /** Null for a phone that isn't paired: it has no one to tell. */
        fun open(context: Context): PersonWatch? = try {
            val backend = createBackend(context)
            if (!isDeviceUser(backend.auth.currentUser?.uid)) null
            else PersonWatch(context.applicationContext, PersonEvents(context.applicationContext, backend)).also { it.load() }
        } catch (e: IllegalStateException) {
            Log.w(TAG, "No server is configured", e)
            null
        }
    }
}

/**
 * Saves person events. Firestore keeps each write on the phone until the server has it, and the
 * phone chooses the ID, so sending again after an outage can't make a second event.
 */
class PersonEvents(context: Context, private val backend: Backend) {
    private val saved = context.getSharedPreferences("pairing", Context.MODE_PRIVATE)
    private var household = saved.getString("householdId", null)
    private var device = saved.getString("deviceId", null)
    private val waiting = mutableListOf<Change>()
    private val waitingTracks = mutableListOf<Pair<Visit, Track>>()

    init {
        // Remembered, so that an event seen while offline doesn't depend on a fresh sign-in.
        backend.auth.currentUser?.getIdToken(false)?.addOnSuccessListener { token ->
            synchronized(this) {
                household = token.claims["householdId"] as? String
                device = token.claims["deviceId"] as? String
                saved.edit().putString("householdId", household).putString("deviceId", device).apply()
                waiting.forEach(::write)
                waiting.clear()
                waitingTracks.forEach { (visit, track) -> write(visit, track) }
                waitingTracks.clear()
            }
        }
    }

    @Synchronized
    fun save(change: Change) {
        if (household == null || device == null) waiting += change else write(change)
    }

    @Synchronized
    fun saveTrack(visit: Visit, track: Track) {
        if (household == null || device == null) waitingTracks += visit to track else write(visit, track)
    }

    /** Kept no longer than the event's video. */
    private fun write(visit: Visit, track: Track) {
        backend.db.document("households/$household/tracks/${visit.id}").set(
            mapOf(
                "version" to 1,
                "eventId" to visit.id,
                "deviceId" to device,
                "startedAt" to Timestamp(Date(visit.startedAtMs)),
                "expiresAt" to Timestamp(Date(visit.startedAtMs + TRACK_KEPT_MS)),
                "width" to track.width,
                "height" to track.height,
                "samples" to track.json(),
            ),
        ).addOnFailureListener { Log.w(TAG, "The server refused the track of ${visit.id}", it) }
    }

    private fun write(change: Change) {
        val visit = change.visit
        val document = backend.db.document("households/$household/events/${visit.id}")
        val ended = visit.endedAtMs?.let { Timestamp(Date(it)) }
        when (change) {
            is Change.Started -> document.set(
                mapOf(
                    "version" to 1,
                    "eventId" to visit.id,
                    "householdId" to household,
                    "deviceId" to device,
                    "type" to "person",
                    "startedAt" to Timestamp(Date(visit.startedAtMs)),
                    "endedAt" to null,
                    "confidence" to visit.confidence.toDouble(),
                    "clipId" to null,
                ),
            )
            is Change.Updated -> document.update("confidence", visit.confidence.toDouble())
            is Change.Ended -> document.update(mapOf("endedAt" to ended, "confidence" to visit.confidence.toDouble()))
        }.addOnFailureListener { Log.w(TAG, "The server refused event ${visit.id}", it) }
    }
}

/** The brightness of the frame, shrunk for the motion check. */
fun greyFrame(image: ImageProxy): ByteArray {
    val plane = image.planes[0]
    val pixels = plane.buffer
    val grey = ByteArray(GREY_WIDTH * GREY_HEIGHT)
    for (y in 0 until GREY_HEIGHT) {
        val row = y * image.height / GREY_HEIGHT * plane.rowStride
        for (x in 0 until GREY_WIDTH) {
            grey[y * GREY_WIDTH + x] = pixels.get(row + x * image.width / GREY_WIDTH * plane.pixelStride)
        }
    }
    return grey
}

fun turn(picture: Bitmap, degrees: Int): Bitmap = if (degrees == 0) picture else {
    val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
    Bitmap.createBitmap(picture, 0, 0, picture.width, picture.height, matrix, true)
}
