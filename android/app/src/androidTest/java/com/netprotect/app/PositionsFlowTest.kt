package com.netprotect.app

import android.Manifest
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
import com.netprotect.app.detect.Sightings
import com.netprotect.app.health.SafetyCheck
import com.netprotect.app.live.PositionsSession
import com.netprotect.app.recording.RecordingStore
import com.netprotect.app.recording.RecordingWish
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource

/**
 * Needs the Firebase emulators. The app is a recording camera phone that "sees" one person, and
 * the test is the owner: positions and a still cross a real WebRTC connection, and the visit's
 * track is saved.
 */
class PositionsFlowTest {
    private val permissions = buildList {
        add(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }

    @get:Rule(order = 0)
    val granted: GrantPermissionRule = GrantPermissionRule.grant(*permissions.toTypedArray())

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @get:Rule(order = 1)
    val clean = object : ExternalResource() {
        override fun before() {
            createBackend(context).auth.signOut()
            RecordingStore.open(context).deleteAll()
            RecordingWish(context).wanted = false
            RecordingWish(context).stoppedForHeat = false
            SafetyCheck(context).done = true
            PersonWatch.loader = {
                object : PeopleFinder {
                    override fun find(upright: android.graphics.Bitmap) = listOf(Person(Box(0.4f, 0.3f, 0.6f, 0.8f), 0.9f))
                    override fun close() = Unit
                }
            }
        }
    }

    @get:Rule(order = 2)
    val compose = createAndroidComposeRule<MainActivity>()

    @Before
    fun skipWhereTheEncoderIsBroken() {
        assumeFalse(Build.VERSION.SDK_INT < 26 && Build.FINGERPRINT.contains("generic"))
    }

    private fun onMain(work: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(work)

    private fun until(what: String, seconds: Int = 40, done: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000
        while (!done()) {
            assertTrue("Never happened: $what", System.currentTimeMillis() < end)
            Thread.sleep(100)
        }
    }

    @Test
    fun theOwnerIsToldWherePeopleAre() {
        val email = "positions${System.currentTimeMillis()}@example.com"
        val owner = OtherPhone(context, "positions-owner")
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
        compose.waitFor("● Recording")

        val deviceId = createBackend(context).auth.currentUser!!.uid.removePrefix("device_")
        val record = owner.backend.db.document("households/$household/devices/$deviceId")
        until("the camera reports that it records") {
            (await(record.get(Source.SERVER)).get("health") as? Map<*, *>)?.get("recording") == true
        }

        var boxes: JSONObject? = null
        var still: JSONObject? = null
        var failure: String? = null
        val session = PositionsSession(
            context, owner.backend, household, deviceId, true, { boxes = it }, { still = it }, { failure = it },
        )
        onMain { session.start() }
        until("positions and a picture arrive. Failure: $failure", seconds = 60) { boxes != null && still != null }
        assertEquals("[[0.4,0.3,0.6,0.8,0.9]]", boxes!!.getJSONArray("boxes").toString())
        assertEquals(deviceId, boxes!!.getString("deviceId"))
        assertEquals(480, still!!.getInt("width"))
        assertTrue(still!!.getString("image").length > 1000)
        onMain { session.close() }
        until("the camera stops looking for this viewer", seconds = 15) { Sightings.listeners.isEmpty() }

        compose.tap("Stop")
        compose.tap("Stop recording")
        compose.waitFor("Start recording")
        val tracks = owner.backend.db.collection("households/$household/tracks")
        until("the visit's track is saved") { !await(tracks.get(Source.SERVER)).isEmpty }
        val track = await(tracks.get(Source.SERVER)).documents.single()
        assertEquals(deviceId, track.getString("deviceId"))
        assertTrue(track.getString("samples")!!.contains("0.4,0.3,0.6,0.8"))
    }

    @After
    fun realModelAgain() {
        PersonWatch.loader = ::PersonModel
    }
}
