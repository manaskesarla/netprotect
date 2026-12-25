/** The words the owner sees about each phone, free of Android so they can be tested on a computer. */
package com.netprotect.app.health

import com.netprotect.app.pairing.Phone

/** A phone that hasn't reported for this long is shown as offline. */
const val OFFLINE_AFTER_MS = 180_000L
/** Recording leaves 2 GB free by deleting old footage, so less than this means something else filled the phone. */
const val ALMOST_FULL_GB = 1.5
private const val SIMULTANEOUS_MS = 120_000L

data class HealthReport(
    val batteryPercent: Int?,
    val charging: Boolean?,
    val temperature: Double?,
    val freeStorageGb: Double?,
    val recording: Boolean,
    val state: HealthState,
    val stoppedForHeat: Boolean,
    val detectionPaused: Boolean = false,
    /** Detection is running: a camera looks for people, or a sensor phone listens. */
    val detecting: Boolean = false,
    /** Another phone has a copy of the last 30 seconds. Null from a phone that doesn't say. */
    val protected: Boolean? = null,
    /** The camera's angles of view in degrees, once the phone has recorded. */
    val horizontalFov: Double? = null,
    val verticalFov: Double? = null,
)

data class PhoneSummary(val headline: String, val problem: Boolean, val advice: List<String> = emptyList())

/** One line saying how a phone is, and what to do about each thing that is wrong. */
fun summary(phone: Phone, nowMs: Long, time: (Long) -> String): PhoneSummary {
    val seen = phone.lastSeenMs
    if (seen == null || phone.status == "offline" || nowMs - seen > OFFLINE_AFTER_MS) {
        // A phone that stopped for heat may go quiet; the reason still matters.
        val why = if (phone.health?.stoppedForHeat == true) "Stopped: phone is too hot. " else ""
        return PhoneSummary(
            why + if (seen == null) "Offline" else "Offline since ${time(seen)}",
            problem = true,
            advice = listOf("Check that the phone is switched on, charged and connected to Wi-Fi."),
        )
    }
    val health = phone.health
    val tooHot = health?.stoppedForHeat == true || health?.state == HealthState.TooHot || phone.status == "overheated"
    val low = health?.batteryPercent?.takeIf { it <= 20 && health.charging == false }

    // Most urgent first: the first problem is the headline.
    val problems = buildList {
        if (tooHot) {
            add(
                (if (health?.recording == true) "Too hot" else "Stopped: phone is too hot") to
                    "Let it cool down out of the sun, then start recording again on that phone.",
            )
        }
        if (low != null && low <= 5) add("Battery almost empty: may stop soon" to "Plug in the charger.")
        if (health?.state == HealthState.Hot && !tooHot) {
            add("Hot: recording at lower quality" to "Move it somewhere cooler with open air around it.")
        }
        if (health?.state == HealthState.Warm && !tooHot) {
            add("Warm: video quality may drop soon" to "Move it out of the sun and away from fabric or paper.")
        }
        if (health?.detectionPaused == true && health.recording) {
            add("Detection paused" to "This phone records but can't look for people. Restart recording on it.")
        }
        if (health?.protected == false && health.recording) {
            add("Not protected" to "Keep a second paired phone recording or listening on the same Wi-Fi.")
        }
        if (health?.freeStorageGb != null && health.freeStorageGb < ALMOST_FULL_GB) {
            add("Storage is almost full" to "Delete other files on that phone.")
        }
        if (low != null && low > 5) add("Battery low" to "Plug in the charger.")
    }
    if (problems.isNotEmpty()) return PhoneSummary(problems.first().first, true, problems.map { it.second })

    val headline = when {
        health == null -> "Connected"
        phone.role == "vibration" -> if (health.detecting) "Listening" else "Connected, not listening"
        phone.role != "camera" -> "Connected"
        !health.recording -> "Connected, not recording"
        health.state == HealthState.Unknown -> "Recording, temperature unknown"
        else -> "Recording normally"
    }
    val advice = if (health?.charging == true) {
        listOf("Charging all the time wears a battery. Check now and then that it isn't swelling.")
    } else {
        emptyList()
    }
    return PhoneSummary(headline, problem = false, advice = advice)
}

fun details(health: HealthReport): List<String> = listOf(
    "Battery: " + (health.batteryPercent?.let { "$it%" } ?: "unknown"),
    "Charging: " + when (health.charging) {
        true -> "yes"
        false -> "no"
        null -> "unknown"
    },
    "Temperature: " + (health.temperature?.let { "%.1f °C".format(it) } ?: "unknown"),
    "Free storage: " + (health.freeStorageGb?.let { "%.1f GB".format(it) } ?: "unknown"),
)

data class HouseEvent(
    val deviceId: String,
    val type: String,
    val startedAtMs: Long,
    val endedAtMs: Long?,
    val batteryPercent: Int? = null,
    val id: String = "",
    val notAPerson: Boolean = false,
    val reason: String? = null,
)

/** One line of the alert list. [personEventId] is set where the owner can say it was not a person. */
data class AlertLine(val text: String, val personEventId: String? = null)

/**
 * The alert list, newest first. Phones that went offline together are one line, because that
 * usually means the home lost power or internet.
 */
fun alertLines(events: List<HouseEvent>, name: (String) -> String, time: (Long) -> String): List<AlertLine> {
    val rest = events.sortedByDescending { it.startedAtMs }.toMutableList()
    val lines = mutableListOf<AlertLine>()
    while (rest.isNotEmpty()) {
        val first = rest.removeAt(0)
        val phone = name(first.deviceId)
        val at = time(first.startedAtMs)
        val personEventId = first.id.takeIf { first.type == "person" && !first.notAPerson }
        val text = when (first.type) {
            "person" -> "$at: Person seen in $phone." + if (first.notAPerson) " Marked as not a person." else ""
            "offline" -> {
                val together = rest.filter { it.type == "offline" && first.startedAtMs - it.startedAtMs <= SIMULTANEOUS_MS }
                rest.removeAll(together.toSet())
                val all = together + first
                val count = all.map { it.deviceId }.distinct().size
                val back = if (all.all { it.endedAtMs != null }) " Back at ${time(all.maxOf { it.endedAtMs!! })}." else ""
                if (count == 1) {
                    "$at: $phone went offline.$back"
                } else {
                    "$at: $count phones went offline together. Check the home's power and internet.$back"
                }
            }
            "knock" -> "$at: Knock on $phone."
            "opened" -> "$at: $phone was opened or moved."
            "forced_entry" -> "$at: Strong impact on $phone."
            "tamper" -> "$at: " + (reasonText(first.reason)?.let { "$phone was moved or disconnected. $it" }
                ?: "The sensor on $phone has moved from its place.")
            "overheat" -> "$at: $phone got too hot."
            "low_battery" -> "$at: $phone battery was at ${first.batteryPercent?.let { "$it%" } ?: "a low level"}."
            else -> "$at: $phone reported ${first.type}."
        }
        lines += AlertLine(text, personEventId)
    }
    return lines
}

/** Why the black box raised an alarm about a camera. */
fun reasonText(reason: String?) = when (reason) {
    "moved" -> "It was lifted or moved."
    "covered" -> "Its picture was covered."
    "power_and_movement" -> "It was unplugged and moved."
    "battery" -> "Its battery ran out."
    "disappeared" -> "It stopped answering."
    else -> null
}
