package com.netprotect.app.detect

import android.graphics.Bitmap
import org.json.JSONArray
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.math.roundToInt

/** One look at the camera's picture: who was found, and the upright picture it was found in. */
class Sight(val atMs: Long, val people: List<Person>, val picture: Bitmap)

/**
 * Whoever wants to know where people are in the picture, now. While anyone is listening the
 * camera looks twice a second, movement or not. Listeners are called on the detection thread.
 */
object Sightings {
    const val EVERY_MS = 500L
    val listeners = CopyOnWriteArraySet<(Sight) -> Unit>()
}

private fun short(value: Float) = (value * 1000).roundToInt() / 1000.0

/** Each person as left, top, right, bottom (fractions of the picture) and how sure the model is. */
fun boxesJson(people: List<Person>) = JSONArray(
    people.map {
        JSONArray(listOf(short(it.box.left), short(it.box.top), short(it.box.right), short(it.box.bottom), short(it.score)))
    },
)
