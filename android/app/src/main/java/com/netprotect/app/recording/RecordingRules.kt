/** The decisions behind recording, kept free of Android so they can be tested on a computer. */
package com.netprotect.app.recording

enum class RecordingState { Idle, Starting, Recording, Stopping, Error }

enum class RecordingEvent { Start, Started, Stop, Stopped, Fail }

/** The next state, or null when the event should be ignored, such as a second Start. */
fun nextState(state: RecordingState, event: RecordingEvent): RecordingState? = when (event) {
    RecordingEvent.Start -> RecordingState.Starting.takeIf { state == RecordingState.Idle || state == RecordingState.Error }
    RecordingEvent.Started -> RecordingState.Recording.takeIf { state == RecordingState.Starting }
    RecordingEvent.Stop -> when (state) {
        RecordingState.Starting, RecordingState.Recording -> RecordingState.Stopping
        RecordingState.Error -> RecordingState.Idle
        else -> null
    }
    RecordingEvent.Stopped -> RecordingState.Idle.takeIf { state == RecordingState.Stopping }
    RecordingEvent.Fail -> RecordingState.Error.takeIf {
        state == RecordingState.Starting || state == RecordingState.Recording
    }
}

const val FRAME_RATE = 15
const val BIT_RATE = 1_000_000

data class VideoSettings(val frameRate: Int, val bitRate: Int)

val NORMAL_VIDEO = VideoSettings(FRAME_RATE, BIT_RATE)
/** Less work for a hot phone. */
val COOL_VIDEO = VideoSettings(10, 600_000)
const val KEYFRAME_SECONDS = 1
const val SEGMENT_MS = 10_000L
private const val GIGABYTE = 1_000_000_000L

/** Space always left free on the phone: 2 GB or a tenth of its storage, whichever is more. */
fun storageReserve(totalBytes: Long) = maxOf(2 * GIGABYTE, totalBytes / 10)

/** How much footage fits, counting what is already recorded as space that can be reused. */
fun hoursThatFit(freeBytes: Long, recordedBytes: Long, reserveBytes: Long, bitRate: Int = BIT_RATE): Double {
    val usable = (freeBytes + recordedBytes - reserveBytes).coerceAtLeast(0)
    return usable * 8.0 / bitRate / 3600
}

/** Allows a few restarts in a short time, so a broken camera can't loop for ever. */
class RestartBudget(private val limit: Int = 3, private val windowMs: Long = 60_000) {
    private val restarts = ArrayDeque<Long>()

    fun allow(nowMs: Long): Boolean {
        while (restarts.isNotEmpty() && nowMs - restarts.first() >= windowMs) restarts.removeFirst()
        if (restarts.size >= limit) return false
        restarts.addLast(nowMs)
        return true
    }
}
