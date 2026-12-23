package com.netprotect.app

import android.Manifest
import android.os.Build
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.netprotect.app.health.HealthState
import com.netprotect.app.health.PhoneHealth
import com.netprotect.app.health.Reading
import com.netprotect.app.health.SafetyCheck
import com.netprotect.app.health.readPhone
import com.netprotect.app.recording.RecordingState
import com.netprotect.app.recording.RecordingStatus
import com.netprotect.app.recording.RecordingStore
import com.netprotect.app.recording.RecordingWish
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource

/** Temperatures are made up here. Nothing is ever really heated. */
class HealthFlowTest {
    private val permissions = buildList {
        add(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }

    @get:Rule(order = 0)
    val granted: GrantPermissionRule = GrantPermissionRule.grant(*permissions.toTypedArray())

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Volatile private var temperature = 30.0

    @get:Rule(order = 1)
    val clean = object : ExternalResource() {
        override fun before() {
            createBackend(context).auth.signOut()
            RecordingStore.open(context).deleteAll()
            RecordingWish(context).wanted = false
            RecordingWish(context).stoppedForHeat = false
            SafetyCheck(context).done = false
            PhoneHealth.source = { Reading(80, true, temperature, 10.0, HealthState.Normal) }
        }
    }

    @get:Rule(order = 2)
    val compose = createAndroidComposeRule<MainActivity>()

    @After
    fun readTheRealPhoneAgain() {
        PhoneHealth.source = ::readPhone
        RecordingWish(context).stoppedForHeat = false
    }

    private fun openCameraMode() {
        compose.tap("Use as camera")
        compose.waitFor("Check this phone first")
        compose.tap("I've checked this phone")
        compose.tap("Record on this phone only")
    }

    @Test
    fun theSafetyCheckIsShownBeforeFirstUseOnly() {
        openCameraMode()
        compose.tap("Back")
        compose.tap("Use as camera")
        compose.waitFor("Pair this phone")
    }

    @Test
    fun aTooHotPhoneStopsAndAsksBeforeStartingAgain() {
        // The Android 7.0 emulator's software encoder crashes on camera input.
        assumeFalse(Build.VERSION.SDK_INT < 26 && Build.FINGERPRINT.contains("generic"))
        openCameraMode()
        compose.tap("Start recording")
        compose.waitFor("● Recording")
        Thread.sleep(3_000)

        temperature = 44.0
        compose.waitFor("Hot: recording at lower quality.")
        Thread.sleep(3_000)
        assertEquals(RecordingState.Recording, RecordingStatus.current.value.state)

        temperature = 47.0
        compose.waitFor("Recording stopped: this phone is too hot.")
        assertTrue(RecordingWish(context).stoppedForHeat)
        assertTrue("The footage must be saved", RecordingStore.open(context).count() >= 2)

        compose.tap("Resume recording")
        compose.waitFor("Still too hot to record. Wait until it is below 38 °C.")

        temperature = 30.0
        compose.waitFor("30.0 °C · Battery 80%, charging")
        Thread.sleep(25_000) // Three cooler readings, 10 seconds apart.
        compose.tap("Resume recording")
        compose.waitFor("Start recording again?")
        compose.tap("Start again")
        compose.waitFor("● Recording")
        compose.tap("Stop")
        compose.tap("Stop recording")
        compose.waitFor("Start recording")
    }
}
