package com.netprotect.app

import android.Manifest
import android.os.Build
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.google.firebase.firestore.Source
import com.netprotect.app.health.SafetyCheck
import com.netprotect.app.live.LiveSender
import com.netprotect.app.live.LiveSession
import com.netprotect.app.live.LiveState
import com.netprotect.app.live.Quality
import com.netprotect.app.recording.RecordingDatabase
import com.netprotect.app.recording.RecordingStore
import com.netprotect.app.recording.RecordingWish
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import kotlin.math.abs

/**
 * Needs the Firebase emulators. The app is a recording camera phone and the test is the owner
 * watching it, so real video crosses a real WebRTC connection on this one device.
 */
class LiveFlowTest {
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
    fun theOwnerWatchesWhileRecordingCarriesOn() {
        val email = "live${System.currentTimeMillis()}@example.com"
        val owner = OtherPhone(context, "live-owner")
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

        fun session(quality: Quality) =
            LiveSession(context, owner.backend, household, deviceId, quality).also { onMain { it.start() } }
        fun LiveSession.awaitPicture() =
            until("live video. Last state: ${view.value}") { view.value.state == LiveState.Live && frames > 10 }

        val first = session(Quality.Single)
        val asked = System.currentTimeMillis()
        first.awaitPicture()
        android.util.Log.i("LiveFlowTest", "Opened in ${System.currentTimeMillis() - asked} ms: ${first.view.value}")
        compose.waitFor("Someone is watching live.")
        onMain { first.close() }
        until("the camera stops sending", seconds = 10) { LiveSender.watching.value == 0 }

        repeat(20) {
            val again = session(if (it % 2 == 0) Quality.Grid else Quality.Single)
            again.awaitPicture()
            onMain { again.close() }
        }
        until("every stream ends", seconds = 10) { LiveSender.watching.value == 0 }

        // Once the camera stops recording, the viewer must not go on calling the picture live.
        val last = session(Quality.Single)
        last.awaitPicture()
        compose.tap("Stop")
        compose.tap("Stop recording")
        compose.waitFor("Start recording")
        until("the viewer says so. Last state: ${last.view.value}", seconds = 60) {
            last.view.value.state == LiveState.Failed
        }
        onMain { last.close() }

        val rows = RecordingDatabase.get(context).segments().all()
        assertTrue("Only ${rows.size} files", rows.size >= 2)
        rows.zipWithNext { before, after ->
            val gap = after.startedAtMs - before.endedAtMs
            assertTrue("Gap of $gap ms", abs(gap) < 700)
        }
    }
}
