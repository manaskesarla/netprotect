/** The person detection decisions, kept free of Android so they can be tested on a computer. */
package com.netprotect.app.detect

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** [confidence] is how sure the model must be; [motion] how much of the picture must change. */
enum class Sensitivity(val wireName: String, val confidence: Float, val motion: Double) {
    Low("low", 0.65f, 0.04),
    Normal("normal", 0.5f, 0.02),
    High("high", 0.4f, 0.01);

    companion object {
        fun of(wireName: String?) = entries.firstOrNull { it.wireName == wireName } ?: Normal
    }
}

const val GREY_WIDTH = 160
const val GREY_HEIGHT = 120
const val MOTION_EVERY_MS = 200L
const val CHECK_EVERY_MS = 500L
/** Finds someone standing still, who makes no motion. */
const val IDLE_CHECK_MS = 30_000L
private const val MOTION_LASTS_MS = 3_000L
const val MATCHES_NEEDED = 3
const val CHECKS_CONSIDERED = 5
const val VISIT_ENDS_MS = 10_000L

/** A pixel must change by this much (of 255), which ignores camera noise. */
private const val PIXEL_CHANGE = 25
/** More of the picture than this changing at once is a light change, or the phone moving. */
private const val WHOLE_PICTURE = 0.6

enum class Motion { None, Moved, WholePicture }

/** Compares each small grey frame with a background that changes slowly. */
class MotionDetector {
    private var background: FloatArray? = null

    fun look(grey: ByteArray, threshold: Double): Motion {
        val before = background
        if (before == null || before.size != grey.size) {
            background = FloatArray(grey.size) { (grey[it].toInt() and 0xff).toFloat() }
            return Motion.None
        }
        var changed = 0
        for (i in grey.indices) {
            val now = grey[i].toInt() and 0xff
            if (abs(now - before[i]) > PIXEL_CHANGE) changed++
            before[i] += (now - before[i]) * 0.05f
        }
        val part = changed.toDouble() / grey.size
        return when {
            part > WHOLE_PICTURE -> Motion.WholePicture.also { background = null }
            part >= threshold -> Motion.Moved
            else -> Motion.None
        }
    }
}

/** One stretch of time with a person in view. */
data class Visit(val id: String, val startedAtMs: Long, val confidence: Float, val endedAtMs: Long? = null)

sealed interface Change {
    val visit: Visit

    data class Started(override val visit: Visit) : Change
    data class Updated(override val visit: Visit) : Change
    data class Ended(override val visit: Visit) : Change
}

/** Turns single model results into visits, so one odd result raises no alert. */
class VisitTracker(private val newId: () -> String) {
    private val checks = ArrayDeque<Pair<Long, Float?>>()
    private var visit: Visit? = null
    private var lastMatchAt = 0L

    /** True while it is worth checking often. */
    val interested get() = visit != null || checks.any { it.second != null }

    /** [score] is how sure the model is that it sees a person, or null for none. */
    fun add(nowMs: Long, score: Float?): Change? {
        checks.addLast(nowMs to score)
        while (checks.size > CHECKS_CONSIDERED || nowMs - checks.first().first >= VISIT_ENDS_MS) checks.removeFirst()
        if (score != null) lastMatchAt = nowMs

        val current = visit
        if (current == null) {
            val matches = checks.filter { it.second != null }
            if (matches.size < MATCHES_NEEDED) return null
            val started = Visit(newId(), matches.first().first, matches.maxOf { it.second!! })
            visit = started
            return Change.Started(started)
        }
        if (nowMs - lastMatchAt >= VISIT_ENDS_MS) return finish()
        if (score == null || score <= current.confidence) return null
        return Change.Updated(current.copy(confidence = score).also { visit = it })
    }

    /** Ends a visit at the last time the person was seen, such as when recording stops. */
    fun finish(): Change? {
        val current = visit ?: return null
        visit = null
        checks.clear()
        return Change.Ended(current.copy(endedAtMs = lastMatchAt))
    }
}

/** Decides when the person model should run. Times are from a clock that never jumps. */
class CheckSchedule {
    private val motion = MotionDetector()
    private var lookedAt: Long? = null
    private var checkedAt: Long? = null
    private var movingUntil = 0L
    private var checkNow = false

    /**
     * [grey] is only read when the motion check is due. A [slow] phone does half as much.
     * Call [checked] when the model really runs, so a skipped check stays due.
     */
    fun due(nowMs: Long, grey: () -> ByteArray, sensitivity: Sensitivity, interested: Boolean, slow: Boolean): Boolean {
        val factor = if (slow) 2 else 1
        if (lookedAt.let { it == null || nowMs - it >= MOTION_EVERY_MS * factor }) {
            lookedAt = nowMs
            when (motion.look(grey(), sensitivity.motion)) {
                Motion.Moved -> movingUntil = nowMs + MOTION_LASTS_MS
                Motion.WholePicture -> checkNow = true
                Motion.None -> Unit
            }
        }
        val wait = if (interested || nowMs < movingUntil) CHECK_EVERY_MS * factor else IDLE_CHECK_MS
        return checkNow || checkedAt.let { it == null || nowMs - it >= wait }
    }

    fun checked(nowMs: Long) {
        checkedAt = nowMs
        checkNow = false
    }
}

/** A rectangle as fractions of a picture's width and height. */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float)

/**
 * A box found in the upright picture, in the coordinates of the camera's own picture, which
 * must be turned [rotationDegrees] clockwise to be upright.
 */
fun toCameraBox(box: Box, rotationDegrees: Int): Box {
    fun point(x: Float, y: Float) = when (rotationDegrees) {
        90 -> y to 1 - x
        180 -> 1 - x to 1 - y
        270 -> 1 - y to x
        else -> x to y
    }
    val (x1, y1) = point(box.left, box.top)
    val (x2, y2) = point(box.right, box.bottom)
    return Box(min(x1, x2), min(y1, y2), max(x1, x2), max(y1, y2))
}
