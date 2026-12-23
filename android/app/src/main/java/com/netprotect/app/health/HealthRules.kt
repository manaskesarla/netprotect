/** The temperature and reporting decisions, kept free of Android so they can be tested on a computer. */
package com.netprotect.app.health

/** Declared from coolest to hottest, after Unknown, so that states can be compared. */
enum class HealthState(val wireName: String) {
    Unknown("unknown"), Normal("normal"), Warm("warm"), Hot("hot"), TooHot("too_hot");

    companion object {
        fun of(wireName: String?) = entries.firstOrNull { it.wireName == wireName } ?: Unknown
    }
}

const val WARM_C = 40.0
const val HOT_C = 43.0
const val TOO_HOT_C = 46.0
/** A phone must fall this far below a limit before leaving that state. */
const val COOLING_MARGIN_C = 2.0
/** After stopping for heat, recording can start again only below this. */
const val RESTART_BELOW_C = 38.0
const val COOLING_READINGS = 3
const val COOLING_SPACING_MS = 10_000L

/** Android reports tenths of a degree. Missing or impossible values are unknown, not normal. */
fun celsius(tenths: Int?): Double? = tenths?.takeIf { it != 0 && it in -200..900 }?.let { it / 10.0 }

fun batteryPercent(level: Int, scale: Int): Int? =
    if (scale > 0 && level in 0..scale) level * 100 / scale else null

/** The state the battery temperature alone calls for, given the state the phone is in. */
fun temperatureState(celsius: Double, current: HealthState): HealthState {
    fun holds(limit: Double, state: HealthState) =
        celsius >= limit || (current >= state && celsius > limit - COOLING_MARGIN_C)
    return when {
        holds(TOO_HOT_C, HealthState.TooHot) -> HealthState.TooHot
        holds(HOT_C, HealthState.Hot) -> HealthState.Hot
        holds(WARM_C, HealthState.Warm) -> HealthState.Warm
        else -> HealthState.Normal
    }
}

/**
 * Turns readings into a state. It gets hotter at once, but cooler only after three cooler
 * readings 10 seconds apart, so the video quality doesn't flicker near a limit.
 */
class HealthTracker {
    var state = HealthState.Unknown
        private set
    private var coolReadings = 0
    private var coolest = HealthState.Unknown
    private var countedAt = 0L

    /** [android] is Android's own overheating status, or null where the phone doesn't have one. */
    fun read(celsius: Double?, android: HealthState?, nowMs: Long): HealthState {
        val byTemperature = celsius?.let { temperatureState(it, state) }
        val system = android ?: HealthState.Unknown
        // Without a temperature, "Android sees no problem" isn't enough to call the phone normal.
        val target = if (byTemperature != null) maxOf(byTemperature, system)
        else if (system >= HealthState.Warm) system else HealthState.Unknown

        when {
            target >= state -> {
                state = target
                coolReadings = 0
            }
            // A missing reading is no proof that a hot phone has cooled.
            target == HealthState.Unknown -> if (state <= HealthState.Normal) state = target else coolReadings = 0
            coolReadings == 0 || nowMs - countedAt >= COOLING_SPACING_MS -> {
                coolest = if (coolReadings == 0) target else maxOf(coolest, target)
                coolReadings++
                countedAt = nowMs
                if (coolReadings >= COOLING_READINGS) {
                    state = coolest
                    coolReadings = 0
                }
            }
            else -> coolest = maxOf(coolest, target)
        }
        return state
    }
}

/** Whether recording may be started again after it stopped for heat. */
fun mayRestart(state: HealthState, celsius: Double?) =
    state != HealthState.TooHot && (celsius == null || celsius < RESTART_BELOW_C)

const val REPORT_EVERY_MS = 60_000L
const val REPORT_SPACING_MS = 10_000L

/**
 * Whether a report is due: every minute, and at once when something important changes,
 * but never a rapid burst.
 */
fun reportDue(sinceLastMs: Long?, changed: Boolean) = sinceLastMs == null ||
    sinceLastMs >= REPORT_EVERY_MS || (changed && sinceLastMs >= REPORT_SPACING_MS)
