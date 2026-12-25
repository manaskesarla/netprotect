/** What movement of a door or window means, kept free of Android so it can be tested on a computer. */
package com.netprotect.app.sensor

import com.netprotect.app.detect.Sensitivity
import kotlin.math.acos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

/** One reading: time in ms, acceleration with gravity in m/s², and how fast the phone turns in rad/s. */
data class Sample(val atMs: Long, val x: Float, val y: Float, val z: Float, val turnRate: Float = 0f)

/** Declared from least to most serious. */
enum class Kind(val wireName: String) { Knock("knock"), Opened("opened"), ForcedEntry("forced_entry") }

data class Features(
    val peak: Double,
    val durationMs: Long,
    val impacts: Int,
    /** Average time between impacts, or 0 with fewer than two. */
    val spacingMs: Long,
    val mean: Double,
    /** The longest stretch of unbroken movement. */
    val longestMs: Long,
    val turnDegrees: Double,
)

/** How a still door or window normally moves, and which way was down. */
data class Baseline(val mean: Double, val deviation: Double, val down: List<Double>)

const val STRONG_PEAK = 10.0
const val REPEATED_PEAK = 6.0
const val REPEATED_IMPACTS = 3
const val OPEN_MOVEMENT_MS = 500L
const val OPEN_TURN_DEGREES = 15.0
const val COOLDOWN_MS = 3_000L
const val CALIBRATION_MS = 60_000L
const val WINDOW_MS = 2_000L

private const val GRAVITY_TAU_S = 0.16
private const val QUIET_ENDS_MS = 1_200L
private const val LONGEST_EPISODE_MS = 4_000L
private const val GAP_MS = 150L
private const val IMPACT_GAP_MS = 120L
private const val DRIFT_TAU_S = 300.0
/** Stronger than this while calibrating means someone touched the door. */
private const val CALIBRATION_LIMIT = 0.8
private const val CALIBRATION_TURN = 0.3
/** Turning slower than this is the sensor's own noise. */
private const val TURN_NOISE = 0.05

fun floorFor(sensitivity: Sensitivity) = when (sensitivity) {
    Sensitivity.Low -> 0.6
    Sensitivity.Normal -> 0.35
    Sensitivity.High -> 0.2
}

/** Movement must rise above this to count. */
fun threshold(baseline: Baseline, sensitivity: Sensitivity): Double {
    val spread = when (sensitivity) {
        Sensitivity.Low -> 8
        Sensitivity.Normal -> 6
        Sensitivity.High -> 4
    }
    return max(baseline.mean + spread * baseline.deviation, floorFor(sensitivity))
}

/** The most serious kind that fits, or null. */
fun classify(f: Features): Kind? = when {
    f.peak >= STRONG_PEAK || (f.impacts >= REPEATED_IMPACTS && f.peak >= REPEATED_PEAK) -> Kind.ForcedEntry
    f.turnDegrees >= OPEN_TURN_DEGREES || f.longestMs >= OPEN_MOVEMENT_MS -> Kind.Opened
    f.impacts >= 1 -> Kind.Knock
    else -> null
}

/** Removes gravity and slow drift, and gives one strength of movement. */
class Cleaner {
    private var gravity: DoubleArray? = null
    private var at = 0L

    fun strength(sample: Sample): Double {
        val reading = doubleArrayOf(sample.x.toDouble(), sample.y.toDouble(), sample.z.toDouble())
        val g = gravity ?: reading.copyOf().also { gravity = it }
        // The time between readings, because phones don't keep the rate they were asked for.
        val seconds = (sample.atMs - at).coerceIn(0, 100) / 1000.0
        at = sample.atMs
        val share = 1 - exp(-seconds / GRAVITY_TAU_S)
        var sum = 0.0
        for (i in 0..2) {
            g[i] += share * (reading[i] - g[i])
            sum += (reading[i] - g[i]) * (reading[i] - g[i])
        }
        return sqrt(sum)
    }

    fun down(): List<Double> = gravity?.toList() ?: listOf(0.0, 0.0, 0.0)
}

/** The angle between two directions of gravity, in degrees. 0 if either is unknown. */
fun tilt(a: List<Double>, b: List<Double>): Double {
    val dot = a.indices.sumOf { a[it] * b[it] }
    val length = sqrt(a.sumOf { it * it } * b.sumOf { it * it })
    return if (length < 1.0) 0.0 else Math.toDegrees(acos((dot / length).coerceIn(-1.0, 1.0)))
}

/** Listens to a still door for a while. A knock during it starts the wait again. */
class Calibrator(private val forMs: Long = CALIBRATION_MS) {
    private var since: Long? = null
    private var count = 0
    private var mean = 0.0
    private var squares = 0.0
    var restarts = 0
        private set
    var done = 0f
        private set

    fun add(sample: Sample, strength: Double, down: List<Double>): Baseline? {
        val first = since ?: sample.atMs.also { since = it }
        // The first moments settle the gravity filter.
        if (sample.atMs - first < 500) return null
        if (strength > CALIBRATION_LIMIT || sample.turnRate > CALIBRATION_TURN) {
            since = null
            count = 0
            mean = 0.0
            squares = 0.0
            done = 0f
            restarts++
            return null
        }
        count++
        val before = mean
        mean += (strength - mean) / count
        squares += (strength - before) * (strength - mean)
        done = ((sample.atMs - first).toFloat() / forMs).coerceAtMost(1f)
        return if (done >= 1f) Baseline(mean, sqrt(squares / count), down) else null
    }
}

data class Detected(val kind: Kind, val features: Features, val startedAtMs: Long, val endedAtMs: Long)

/** Gathers one stretch of movement, measures it and says what it was. */
class Detector(var baseline: Baseline) {
    var sensitivity = Sensitivity.Normal
    private var startedAt: Long? = null
    private var lastAt = 0L
    private var previousAt = 0L
    private var runFrom = 0L
    private var longest = 0L
    private var peak = 0.0
    private var sum = 0.0
    private var count = 0
    private var turned = 0.0
    private val impacts = mutableListOf<Long>()
    private var aboveAt: Long? = null
    private val lastEvent = mutableMapOf<Kind, Long>()

    fun add(sample: Sample, strength: Double): Detected? {
        val at = sample.atMs
        val limit = threshold(baseline, sensitivity)
        val turning = sample.turnRate > TURN_NOISE * 3
        val active = strength > limit || turning
        val seconds = (at - previousAt).coerceIn(0, 100) / 1000.0
        previousAt = at

        if (startedAt == null) {
            if (!active) {
                // Follows slow changes in the background, but only while nothing happens.
                baseline = baseline.copy(mean = baseline.mean + (strength - baseline.mean) * seconds / DRIFT_TAU_S)
                return null
            }
            startedAt = at
            runFrom = at
            lastAt = at
        }
        if (active) {
            if (at - lastAt > GAP_MS) runFrom = at
            longest = max(longest, at - runFrom)
            lastAt = at
        }
        if (strength > limit) {
            // A new impact starts after a short quiet; ringing that dies away is the same one.
            if (strength > 0.3 * peak && at - (aboveAt ?: (at - IMPACT_GAP_MS - 1)) > IMPACT_GAP_MS) impacts += at
            aboveAt = at
            sum += strength
            count++
        }
        peak = max(peak, strength)
        if (sample.turnRate > TURN_NOISE) turned += Math.toDegrees(sample.turnRate.toDouble()) * seconds

        val from = startedAt!!
        if (at - lastAt < QUIET_ENDS_MS && at - from < LONGEST_EPISODE_MS) return null
        return finish(from)
    }

    private fun finish(from: Long): Detected? {
        val features = Features(
            peak = peak,
            durationMs = lastAt - from,
            impacts = impacts.size,
            spacingMs = if (impacts.size < 2) 0 else (impacts.last() - impacts.first()) / (impacts.size - 1),
            mean = if (count == 0) 0.0 else sum / count,
            longestMs = longest,
            turnDegrees = turned,
        )
        val end = lastAt
        startedAt = null
        longest = 0
        peak = 0.0
        sum = 0.0
        count = 0
        turned = 0.0
        impacts.clear()
        aboveAt = null

        val kind = classify(features) ?: return null
        lastEvent[kind]?.let { if (from - it < COOLDOWN_MS) return null }
        lastEvent[kind] = end
        return Detected(kind, features, from, end)
    }
}

/** What the guided setup saw: how strong each attempt that was recognised was, and how many weren't. */
data class Trial(val expected: Kind, val found: List<Detected>, val asked: Int) {
    val recognised get() = found.count { it.kind == expected }.coerceAtMost(asked)
}

/** The least jumpy setting that still catches the weakest thing tried, with room to spare. */
fun suggest(trials: List<Trial>, current: Sensitivity): Sensitivity {
    val missed = trials.any { it.recognised < it.asked }
    val weakest = trials.flatMap { it.found }.minOfOrNull { it.features.peak }
    if (weakest == null) return Sensitivity.High
    // Entries run from Low to High.
    val byStrength = Sensitivity.entries.firstOrNull { weakest >= floorFor(it) * 2 } ?: Sensitivity.High
    // A miss means the current setting is not sensitive enough.
    return if (missed) maxOf(byStrength, Sensitivity.entries[(current.ordinal + 1).coerceAtMost(Sensitivity.High.ordinal)]) else byStrength
}
