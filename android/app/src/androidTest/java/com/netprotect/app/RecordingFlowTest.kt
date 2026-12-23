package com.netprotect.app

import android.Manifest
import android.media.MediaMetadataRetriever
import android.os.Build
import android.view.Surface
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.google.firebase.firestore.Source
import com.netprotect.app.health.SafetyCheck
import com.netprotect.app.recording.RecordingService
import com.netprotect.app.recording.RecordingState
import com.netprotect.app.recording.RecordingStatus
import com.netprotect.app.recording.RecordingStore
import com.netprotect.app.recording.RecordingWish
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import java.io.File
import kotlin.math.abs

/** Uses the camera. Needs no server: recording works on a phone on its own. */
class RecordingFlowTest {
    private val permissions = buildList {
        add(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }

    @get:Rule(order = 0)
    val granted: GrantPermissionRule = GrantPermissionRule.grant(*permissions.toTypedArray())

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** Runs before the app opens, so it starts signed out whatever earlier tests left behind. */
    @get:Rule(order = 1)
    val clean = object : ExternalResource() {
        override fun before() {
            createBackend(context).auth.signOut()
            SafetyCheck(context).done = true
            RecordingWish(context).stoppedForHeat = false
            RecordingStore.open(context).deleteAll()
            RecordingWish(context).wanted = false
        }
    }

    @get:Rule(order = 2)
    val compose = createAndroidComposeRule<MainActivity>()

    @Before
    fun skipWhereTheEncoderIsBroken() {
        // The Android 7.0 emulator's software encoder crashes on camera input. Real phones are a separate test.
        assumeFalse(Build.VERSION.SDK_INT < 26 && Build.FINGERPRINT.contains("generic"))
    }

    @Test
    fun recordsBackToBackFilesFromStartToStop() {
        compose.tap("Use as camera")
        compose.tap("Record on this phone only")
        compose.tap("Start recording")
        // More starts while the first is under way must not make a second recording.
        repeat(3) { RecordingService.start(context, Surface.ROTATION_0) }
        compose.waitFor("● Recording")
        Thread.sleep(35_000)

        compose.tap("Stop")
        compose.waitFor("Stop recording?")
        compose.tap("Stop recording")
        compose.waitFor("Start recording")
        assertEquals(RecordingState.Idle, RecordingStatus.current.value.state)
        assertFalse(RecordingWish(context).wanted)

        val folder = File(context.filesDir, "recordings")
        val files = folder.listFiles()!!.map { it.name }.sorted()
        val rows = com.netprotect.app.recording.RecordingDatabase.get(context).segments().all()
        assertTrue("Only ${files.size} files", files.size >= 4)
        assertEquals("The index must match the folder", files, rows.map { it.fileName }.sorted())

        rows.forEach { row ->
            val reader = MediaMetadataRetriever()
            reader.setDataSource(File(folder, row.fileName).path)
            val duration = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
            reader.release()
            assertTrue("${row.fileName} is $duration ms", duration in 1..11_500)
        }
        rows.dropLast(1).forEach { assertTrue("Short file", it.endedAtMs - it.startedAtMs >= 9_500) }
        rows.zipWithNext { before, after ->
            val gap = after.startedAtMs - before.endedAtMs
            assertTrue("Gap of $gap ms", abs(gap) < 700)
        }
    }

    /** Needs the Firebase emulators. The test is the owner, the app is the old phone. */
    @Test
    fun removingAPairedPhoneStopsItsRecording() {
        val email = "record${System.currentTimeMillis()}@example.com"
        val owner = OtherPhone(context, "recording-owner")
        val user = await(owner.auth.createUserWithEmailAndPassword(email, "correct-horse")).user!!
        await(user.sendEmailVerification())
        Inbox.open(Inbox.link(email, "VERIFY_EMAIL"))
        await(user.reload())
        await(user.getIdToken(true))
        owner.call("createHousehold", mapOf("name" to "Home"))
        val code = owner.call("createPairingCode")["code"] as String

        compose.tap("Use as camera")
        compose.tap("Type code instead")
        compose.type("8-character code", code)
        compose.tap("Continue")
        compose.tap("Hallway")
        compose.tap("Join")
        compose.tap("Start recording")
        compose.waitFor("● Recording")

        // The app's health report must get past the server's rules.
        val backend = createBackend(context)
        val deviceId = backend.auth.currentUser!!.uid.removePrefix("device_")
        val household = await(backend.auth.currentUser!!.getIdToken(false)).claims["householdId"]
        val record = backend.db.document("households/$household/devices/$deviceId")
        compose.waitUntil(30_000) {
            val health = await(record.get(Source.SERVER)).get("health") as? Map<*, *>
            health?.get("recording") == true
        }

        owner.call("removeDevice", mapOf("deviceId" to deviceId))
        compose.waitFor("Delete the recordings saved on this phone?")
        assertEquals(RecordingState.Idle, RecordingStatus.current.value.state)
        assertFalse(RecordingWish(context).wanted)

        compose.tap("Delete recordings")
        compose.waitFor("Use as camera")
        assertEquals(0, RecordingStore.open(context).count())
        assertEquals(0, File(context.filesDir, "recordings").list()!!.size)
    }
}
