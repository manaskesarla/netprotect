package com.netprotect.app

import android.Manifest
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.google.firebase.firestore.Source
import com.netprotect.app.detect.Box
import com.netprotect.app.detect.PeopleFinder
import com.netprotect.app.detect.Person
import com.netprotect.app.detect.PersonModel
import com.netprotect.app.detect.PersonWatch
import com.netprotect.app.health.SafetyCheck
import com.netprotect.app.recording.RecordingDatabase
import com.netprotect.app.recording.RecordingStore
import com.netprotect.app.recording.RecordingWish
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import kotlin.math.abs

/**
 * Needs the Firebase emulators. The app is a recording camera phone. The real model runs on
 * the camera's frames, and the test decides when to pretend it saw someone.
 */
class PersonFlowTest {
    private val permissions = buildList {
        add(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }

    @get:Rule(order = 0)
    val granted: GrantPermissionRule = GrantPermissionRule.grant(*permissions.toTypedArray())

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Volatile private var someone = false
    @Volatile private var modelRuns = 0

    @get:Rule(order = 1)
    val clean = object : ExternalResource() {
        override fun before() {
            createBackend(context).auth.signOut()
            RecordingStore.open(context).deleteAll()
            RecordingWish(context).wanted = false
            RecordingWish(context).stoppedForHeat = false
            SafetyCheck(context).done = true
            PersonWatch.loader = {
                val model = PersonModel(it)
                object : PeopleFinder {
                    override fun find(upright: Bitmap): List<Person> {
                        val real = model.find(upright)
                        modelRuns++
                        return if (someone) listOf(Person(Box(0.2f, 0.2f, 0.6f, 0.9f), 0.9f)) else real
                    }

                    override fun close() = model.close()
                }
            }
        }
    }

    @get:Rule(order = 2)
    val compose = createAndroidComposeRule<MainActivity>()

    @After
    fun useTheModelAgain() {
        PersonWatch.loader = ::PersonModel
    }

    @Before
    fun skipWhereTheEncoderIsBroken() {
        assumeFalse(Build.VERSION.SDK_INT < 26 && Build.FINGERPRINT.contains("generic"))
    }

    private fun until(what: String, seconds: Int = 60, done: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000
        while (!done()) {
            assertTrue("Never happened: $what", System.currentTimeMillis() < end)
            Thread.sleep(250)
        }
    }

    @Test
    fun aVisitBecomesOneEventEvenWhenSeenOffline() {
        val email = "person${System.currentTimeMillis()}@example.com"
        val owner = OtherPhone(context, "person-owner")
        val user = await(owner.auth.createUserWithEmailAndPassword(email, "correct-horse")).user!!
        await(user.sendEmailVerification())
        Inbox.open(Inbox.link(email, "VERIFY_EMAIL"))
        await(user.reload())
        await(user.getIdToken(true))
        val household = owner.call("createHousehold", mapOf("name" to "Home"))["householdId"] as String
        val code = owner.call("createPairingCode")["code"] as String

        compose.tap("Use as camera")
        compose.tap("Type code instead")
        compose.type("8-character code", code)
        compose.tap("Continue")
        compose.tap("Hallway")
        compose.tap("Join")
        compose.tap("Start recording")
        compose.waitFor("Watching for people.")

        val database = owner.backend.db
        fun events() = await(database.collection("households/$household/events").get(Source.SERVER)).documents
            .filter { it.getString("type") == "person" }
        val deviceId = createBackend(context).auth.currentUser!!.uid.removePrefix("device_")
        fun alertedAt() = await(database.document("households/$household/devices/$deviceId").get(Source.SERVER))
            .getTimestamp("lastPersonAlertAt")

        until("the model runs on camera frames") { modelRuns > 0 }
        someone = true
        until("an event reaches the server") { events().size == 1 }
        until("the owner is alerted") { alertedAt() != null }
        val first = alertedAt()
        Thread.sleep(3_000)
        assertEquals("One visit, one event", 1, events().size)
        someone = false
        until("the event ends") { events().single().getTimestamp("endedAt") != null }

        // A second visit while the camera phone has no connection.
        val camera = createBackend(context).db
        await(camera.disableNetwork())
        someone = true
        Thread.sleep(35_000) // Long enough for the next idle check, then three matches.
        someone = false
        Thread.sleep(12_000)
        assertEquals(1, events().size)
        await(camera.enableNetwork())
        until("the offline event arrives") { events().size == 2 }
        Thread.sleep(3_000)
        assertEquals("It must arrive once", 2, events().size)
        assertTrue(events().all { it.getTimestamp("endedAt") != null })
        // Two visits within two minutes would give one alert; further apart, two.
        val starts = events().map { it.getTimestamp("startedAt")!!.toDate().time }.sorted()
        if (starts[1] - starts[0] < 120_000) assertEquals(first, alertedAt())

        compose.tap("Stop")
        compose.tap("Stop recording")
        compose.waitFor("Start recording")
        val rows = RecordingDatabase.get(context).segments().all()
        assertTrue("Only ${rows.size} files", rows.size >= 4)
        rows.zipWithNext { before, after ->
            val gap = after.startedAtMs - before.endedAtMs
            assertTrue("Gap of $gap ms", abs(gap) < 700)
        }
    }
}
