/** The live view decisions, kept free of Android so they can be tested on a computer. */
package com.netprotect.app.live

import com.netprotect.app.health.HealthState

enum class Quality(val wireName: String, val width: Int, val height: Int, val fps: Int) {
    Grid("grid", 320, 240, 5),
    Single("single", 640, 480, 15),
}

/** A warm phone sends the lowest quality, so live view gives way before recording does. */
fun sentQuality(requested: Quality, health: HealthState) =
    if (health >= HealthState.Warm) Quality.Grid else requested

private val RETRY_SECONDS = listOf(1, 2, 4, 8)

/** How long to wait before retry number [attempt] (from 0), or null when the user must ask. */
fun retryDelayMs(attempt: Int): Long? = RETRY_SECONDS.getOrNull(attempt)?.let { it * 1000L }

/** A picture older than this is never called live. */
const val STALE_MS = 3_000L
const val LOST_MS = 8_000L
const val CONNECT_TIMEOUT_MS = 20_000L

fun isFresh(lastFrameAtMs: Long, nowMs: Long) = lastFrameAtMs > 0 && nowMs - lastFrameAtMs < STALE_MS
