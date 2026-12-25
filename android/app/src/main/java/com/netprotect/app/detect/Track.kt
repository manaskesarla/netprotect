package com.netprotect.app.detect

import org.json.JSONArray

/** About two minutes of one person, at two looks a second. */
private const val MOST_SAMPLES = 240

/** Where people were in the picture during one visit, to replay it in the 3D house later. */
class Track(private val startedAtMs: Long) {
    private val samples = ArrayList<Pair<Long, List<Person>>>()
    private var every = 1
    private var seen = 0
    var width = 0
        private set
    var height = 0
        private set

    fun add(atMs: Long, people: List<Person>, width: Int, height: Int) {
        // A turned picture would need another calibration, so only one shape is kept.
        if (this.width != 0 && (width != this.width || height != this.height)) return
        this.width = width
        this.height = height
        if (seen++ % every != 0) return
        samples += (atMs - startedAtMs) to people
        if (samples.size > MOST_SAMPLES) {
            // A long visit is kept whole, just less finely.
            val thinned = samples.filterIndexed { i, _ -> i % 2 == 0 }
            samples.clear()
            samples.addAll(thinned)
            every *= 2
        }
    }

    val isEmpty get() = samples.all { it.second.isEmpty() }

    /** Times are milliseconds after the visit started. */
    fun json(): String = JSONArray(samples.map { JSONArray().put(it.first).put(boxesJson(it.second)) }).toString()
}
