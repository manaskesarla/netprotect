/** When to lock a copy and when to tell the owner, free of Android so it can be tested on a computer. */
package com.netprotect.app.blackbox

const val LOCK_AFTER_MS = 3_000L
const val ALERT_AFTER_MS = 15_000L
const val KEEP_LOCKED_MS = 10 * 60_000L
private const val ALARM_AGAIN_MS = 2 * 60_000L

/** Why the owner is told. */
enum class Reason(val wireName: String) {
    Moved("moved"), Covered("covered"), Unplugged("power_and_movement"), Battery("battery"), Gone("disappeared")
}

sealed interface Action {
    /** Set the last 30 seconds aside. */
    data object Lock : Action
    /** Upload the locked copy, and tell the owner unless [reason] is null. */
    data class Save(val reason: Reason?) : Action
    /** The camera is fine: forget the locked copy. */
    data object Forget : Action
}

/** What the phone that stores the copy knows about one camera. */
class CameraWatch(nowMs: Long) {
    private var heardAt = nowMs
    private var lockedAt: Long? = null
    private var saved = false
    private var alarmedAt: Long? = null
    var finished = false
        private set

    fun heard(nowMs: Long) {
        // Back in time: the locked copy is kept for a while, without alerting.
        if (nowMs - heardAt < ALERT_AFTER_MS) saved = false
        heardAt = nowMs
    }

    /** A normal Stop. Nothing happened. */
    fun stopped() {
        finished = true
    }

    fun alarm(reason: Reason, nowMs: Long): List<Action> {
        heardAt = nowMs
        if (alarmedAt?.let { nowMs - it < ALARM_AGAIN_MS } == true) return emptyList()
        alarmedAt = nowMs
        lockedAt = nowMs
        saved = true
        return listOf(Action.Lock, Action.Save(reason))
    }

    /**
     * [networkFailed]: this phone has lost the network too, or several cameras went quiet at
     * once, so it is probably the router or the power and not a burglar. The copy is still saved.
     */
    fun tick(nowMs: Long, networkFailed: Boolean): List<Action> {
        if (finished) return emptyList()
        val quiet = nowMs - heardAt
        val locked = lockedAt
        return when {
            locked == null -> if (quiet >= LOCK_AFTER_MS) {
                lockedAt = nowMs
                listOf(Action.Lock)
            } else {
                emptyList()
            }
            !saved && quiet >= ALERT_AFTER_MS -> {
                saved = true
                val told = alarmedAt?.let { nowMs - it < ALARM_AGAIN_MS } == true
                listOf(Action.Save(Reason.Gone.takeUnless { networkFailed || told }))
            }
            quiet < LOCK_AFTER_MS && nowMs - locked >= KEEP_LOCKED_MS -> {
                lockedAt = null
                listOf(Action.Forget)
            }
            else -> emptyList()
        }
    }
}

private const val SHARP = 2.5
private const val TILTED = 15.0
private const val COVERED_FOR_MS = 3_000L
private const val UNPLUG_WINDOW_MS = 5_000L
const val EMPTY_BATTERY = 3

/** Signs on the camera phone that someone is interfering with it. */
class TamperSense {
    private var unpluggedAt: Long? = null
    private var movedAt: Long? = null
    private var charging: Boolean? = null
    private var batteryTold = false
    private var light: Double? = null
    private var coveredSince: Long? = null
    private var coveredTold = false

    /** [strength] is movement with gravity removed, [tilted] the angle from how the phone was left. */
    fun motion(strength: Double, tilted: Double, nowMs: Long): Reason? {
        if (strength < SHARP && tilted < TILTED) return null
        movedAt = nowMs
        return if (unpluggedAt?.let { nowMs - it <= UNPLUG_WINDOW_MS } == true) Reason.Unplugged else Reason.Moved
    }

    /** A power cut alone is not tampering. */
    fun power(isCharging: Boolean, percent: Int?, nowMs: Long): Reason? {
        val was = charging
        charging = isCharging
        if (was == true && !isCharging) {
            unpluggedAt = nowMs
            if (movedAt?.let { nowMs - it <= UNPLUG_WINDOW_MS } == true) return Reason.Unplugged
        }
        if (percent != null && percent <= EMPTY_BATTERY && !isCharging && !batteryTold) {
            batteryTold = true
            return Reason.Battery
        }
        return null
    }

    /**
     * [mean] and [spread] are of the picture's brightness, 0 to 255. A covering hand or cloth
     * leaves a dark picture with no shapes in it. A lamp turning off leaves dimmer shapes.
     */
    fun picture(mean: Double, spread: Double, nowMs: Long): Reason? {
        val usual = light
        val blank = spread < 4 && mean < 40
        if (!blank) {
            light = if (usual == null) mean else usual + (mean - usual) * 0.05
            coveredSince = null
            coveredTold = false
            return null
        }
        // Only a sudden change counts: a room that was always dark isn't being covered.
        if (usual == null || usual - mean < 20) return null
        val since = coveredSince ?: nowMs.also { coveredSince = it }
        if (coveredTold || nowMs - since < COVERED_FOR_MS) return null
        coveredTold = true
        return Reason.Covered
    }
}
