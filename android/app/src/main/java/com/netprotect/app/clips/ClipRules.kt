/** The decisions about clips, kept free of Android so they can be tested on a computer. */
package com.netprotect.app.clips

const val PRE_ROLL_MS = 5_000L
const val POST_ROLL_MS = 5_000L
const val MAX_CLIP_MS = 60_000L
const val KEEP_CLIP_MS = 7 * 24 * 3600_000L

/** Footage still to be turned into clips. [toMs] is null while the person is still there. */
data class Want(val fromMs: Long, val toMs: Long?, val part: Int)

/** The next clip to cut. [rest] is what is left afterwards, or null if nothing is. */
data class Cut(val fromMs: Long, val toMs: Long, val rest: Want?)

/**
 * What can be cut now, or null to wait. [coveredMs] is where the finished recording files end.
 * A long visit is cut into 60-second clips as it goes.
 *
 * @param stopped recording has stopped, so no more files are coming
 */
fun nextCut(want: Want, coveredMs: Long, stopped: Boolean): Cut? {
    val limit = want.fromMs + MAX_CLIP_MS
    val end = want.toMs
    if (end != null && end <= limit) {
        if (coveredMs < end && !stopped) return null
        val to = minOf(end, coveredMs)
        return if (to > want.fromMs) Cut(want.fromMs, to, null) else null
    }
    if (coveredMs >= limit) return Cut(want.fromMs, limit, want.copy(fromMs = limit, part = want.part + 1))
    return if (stopped && coveredMs > want.fromMs) Cut(want.fromMs, coveredMs, null) else null
}

/** The same every time for one event and part, so nothing is stored or sent twice. */
fun clipId(eventId: String, part: Int) = "clip_${eventId.removePrefix("evt_")}_$part"

/** Joins back-to-back files into the stretches of time that were recorded. */
fun periods(files: List<Pair<Long, Long>>, gapMs: Long = 2_000, limit: Int = 200): List<Pair<Long, Long>> {
    val joined = mutableListOf<Pair<Long, Long>>()
    for ((from, to) in files.sortedBy { it.first }) {
        val last = joined.lastOrNull()
        if (last != null && from - last.second <= gapMs) joined[joined.lastIndex] = last.first to maxOf(to, last.second)
        else joined += from to to
    }
    return joined.takeLast(limit)
}

/** What the timeline says about an event's video, or null when it is ready to play. */
fun videoState(status: String?, note: String?): String? = when {
    status == "uploaded" -> null
    note == "daily_limit" -> "Daily upload limit reached. The video is on the camera phone."
    status == "uploading" -> "Uploading"
    status == "failed" -> "Upload failed"
    else -> "Waiting to upload"
}
