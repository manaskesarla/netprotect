package com.netprotect.app

import android.app.Notification
import android.app.NotificationManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.netprotect.app.alerts.AlertSettings
import com.netprotect.app.alerts.showPersonAlert
import com.netprotect.app.detect.Change
import com.netprotect.app.detect.CheckSchedule
import com.netprotect.app.detect.GREY_HEIGHT
import com.netprotect.app.detect.GREY_WIDTH
import com.netprotect.app.detect.PersonModel
import com.netprotect.app.detect.Sensitivity
import com.netprotect.app.detect.VisitTracker
import com.netprotect.app.detect.turn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/** The real model and the notification, with no server or camera. */
class PersonModelTest {
    @get:Rule
    val notifications: GrantPermissionRule = if (Build.VERSION.SDK_INT >= 33) {
        GrantPermissionRule.grant(android.Manifest.permission.POST_NOTIFICATIONS)
    } else {
        GrantPermissionRule.grant()
    }

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val photo = instrumentation.context.assets.open("person.jpg").use(BitmapFactory::decodeStream)

    private fun emptyRoom() = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GRAY) }

    /** The photo standing [left] pixels into an empty room. */
    private fun room(left: Int) = emptyRoom().also {
        Canvas(it).drawBitmap(photo, null, Rect(left, 0, left + 410, 480), null)
    }

    private fun PersonModel.seesAPerson(picture: Bitmap) = find(picture).any { it.score >= Sensitivity.Normal.confidence }

    @Test
    fun findsAPersonInPortraitAndTurnedFrames() {
        PersonModel(context).use { model ->
            assertTrue(model.seesAPerson(photo))
            // A sideways camera picture, turned upright the way the app does it.
            listOf(90, 180, 270).forEach { rotation ->
                val sensor = turn(photo, 360 - rotation)
                assertTrue("Rotation $rotation", model.seesAPerson(turn(sensor, rotation)))
            }
            assertTrue(!model.seesAPerson(emptyRoom()))
        }
    }

    /** Runs frames through the same motion check, model and visit rules as a recording phone. */
    private fun visits(frames: Sequence<Pair<Long, Bitmap>>): List<Change> {
        val schedule = CheckSchedule()
        var ids = 0
        val tracker = VisitTracker { "evt_${++ids}" }
        val changes = mutableListOf<Change>()
        PersonModel(context).use { model ->
            for ((now, picture) in frames) {
                val grey = {
                    val small = Bitmap.createScaledBitmap(picture, GREY_WIDTH, GREY_HEIGHT, true)
                    ByteArray(GREY_WIDTH * GREY_HEIGHT) {
                        Color.green(small.getPixel(it % GREY_WIDTH, it / GREY_WIDTH)).toByte()
                    }
                }
                if (!schedule.due(now, grey, Sensitivity.Normal, tracker.interested, slow = false)) continue
                schedule.checked(now)
                val score = model.find(picture).map { it.score }.filter { it >= Sensitivity.Normal.confidence }.maxOrNull()
                tracker.add(now, score)?.let(changes::add)
            }
        }
        tracker.finish()?.let(changes::add)
        return changes
    }

    @Test
    fun walkingThroughOnceMakesOneVisit() {
        // Made from a still photo: 3 seconds empty, 6 seconds crossing the picture, 15 seconds empty.
        val frames = (0L until 24_000L step 100).asSequence().map { now ->
            now to if (now in 3_000..9_000) room(((now - 3_000) / 6_000.0 * 200).toInt()) else emptyRoom()
        }
        val changes = visits(frames)
        assertEquals(changes.toString(), 1, changes.count { it is Change.Started })
        assertEquals(1, changes.count { it is Change.Ended })
    }

    @Test
    fun theEmptySampleVideoMakesNone() {
        val file = File(context.cacheDir, "no-person.mp4")
        instrumentation.context.assets.open("no-person.mp4").use { from -> file.outputStream().use(from::copyTo) }
        val reader = MediaMetadataRetriever().apply { setDataSource(file.path) }
        val length = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        val frames = (0L until length step 200).asSequence().map {
            it to reader.getFrameAtTime(it * 1000, MediaMetadataRetriever.OPTION_CLOSEST)!!.copy(Bitmap.Config.ARGB_8888, false)
        }
        assertEquals(emptyList<Change>(), visits(frames))
        reader.release()
    }

    @Test
    fun theLockScreenCanHideTheRoom() {
        val manager = context.getSystemService(NotificationManager::class.java)
        fun shown(id: String): Notification {
            repeat(50) {
                manager.activeNotifications.firstOrNull { it.tag == id }?.let { return it.notification }
                Thread.sleep(100)
            }
            throw AssertionError("No notification")
        }
        val settings = AlertSettings(context)
        try {
            settings.hideRoomName = false
            showPersonAlert(context, "Person seen in Hallway", "evt_a")
            val open = shown("evt_a")
            assertEquals("Person seen in Hallway", open.extras.getString(Notification.EXTRA_TITLE))
            assertNull(open.publicVersion)

            settings.hideRoomName = true
            showPersonAlert(context, "Person seen in Hallway", "evt_b")
            val hidden = shown("evt_b")
            assertEquals(Notification.VISIBILITY_PRIVATE, hidden.visibility)
            assertEquals("Person seen", hidden.publicVersion.extras.getString(Notification.EXTRA_TITLE))
        } finally {
            settings.hideRoomName = false
            manager.cancelAll()
        }
    }
}
