package com.netprotect.app

import android.Manifest
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.os.Build
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.google.firebase.firestore.Source
import com.netprotect.app.clips.UploadSettings
import com.netprotect.app.clips.clearDownloads
import com.netprotect.app.clips.durationMsOf
import com.netprotect.app.live.FootageSession
import com.netprotect.app.live.LiveSender
import java.io.File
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
 * Needs the Firebase emulators. A recording camera phone sees a pretend visit; the owner then
 * fetches the uploaded clip, and older footage straight from the camera over WebRTC.
 */
class ClipFlowTest {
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
            UploadSettings(context).wifiOnly = true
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

    @After
    fun reconnect() = shell("svc wifi enable")

    private fun shell(command: String) {
        val output = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes() }
    }

    private fun onMain(work: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(work)

    @Test
    fun aVisitBecomesAClipTheOwnerCanPlay() {
        val email = "clip${System.currentTimeMillis()}@example.com"
        val owner = OtherPhone(context, "clip-owner")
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
        until("the model runs on camera frames") { modelRuns > 0 }

        val database = owner.backend.db
        val clips = database.collection("households/$household/clips")
        fun found() = await(clips.get(Source.SERVER)).documents

        // Mobile data only: a clip may not use it unless the owner of the phone allows that.
        shell("svc wifi disable")
        Thread.sleep(8_000) // Footage from before the visit.
        someone = true
        until("an event reaches the server") {
            await(database.collection("households/$household/events").get(Source.SERVER)).size() == 1
        }
        Thread.sleep(4_000)
        someone = false
        until("the clip is announced", seconds = 60) { found().size == 1 }
        Thread.sleep(15_000)
        assertEquals("Wi-Fi only", "waiting", found().single().getString("uploadStatus"))
        shell("svc wifi enable")
        until("the clip is uploaded. Records: ${found().map { it.data }}", seconds = 120) {
            found().singleOrNull()?.getString("uploadStatus") == "uploaded"
        }
        val clip = found().single()
        val seconds = clip.getDouble("durationSeconds")!!
        assertTrue("$seconds s", seconds in 10.0..60.0)
        val event = await(database.document("households/$household/events/${clip.getString("eventId")}").get(Source.SERVER))
        assertEquals(clip.id, event.getString("clipId"))

        val file = File(context.cacheDir, "downloaded.mp4")
        await(owner.backend.storage.reference.child("households/$household/clips/${clip.id}.mp4").getFile(file))
        assertEquals(seconds, durationMsOf(file)!! / 1000.0, 0.5)
        file.delete()

        // Older footage comes from the camera itself.
        val deviceId = createBackend(context).auth.currentUser!!.uid.removePrefix("device_")
        val session = FootageSession(context, owner.backend, household, deviceId)
        onMain { session.start() }
        until("the recorded times arrive. ${session.view.value}") { session.view.value.periods.isNotEmpty() }
        compose.waitFor("Someone is watching live.")
        val from = session.view.value.periods.first().first
        onMain { session.get(from) }
        until("the footage arrives. ${session.view.value}") { session.view.value.video != null }
        val footage = durationMsOf(session.view.value.video!!)!!
        assertTrue("$footage ms of footage", footage > 15_000)
        // A time long before recording began has nothing near it.
        onMain { session.get(from - 3_600_000) }
        until("the camera says it has nothing. ${session.view.value}") { session.view.value.message != null }
        onMain { session.close() }
        until("the camera stops sharing", seconds = 10) { LiveSender.watching.value == 0 }

        compose.tap("Stop")
        compose.tap("Stop recording")
        compose.waitFor("Start recording")
        val rows = RecordingDatabase.get(context).segments().all()
        rows.zipWithNext { before, after ->
            val gap = after.startedAtMs - before.endedAtMs
            assertTrue("Gap of $gap ms", abs(gap) < 700)
        }
        clearDownloads(context)
    }
}
