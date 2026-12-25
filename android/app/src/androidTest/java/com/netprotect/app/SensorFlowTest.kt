package com.netprotect.app

import android.Manifest
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.google.firebase.firestore.Source
import com.netprotect.app.health.SafetyCheck
import com.netprotect.app.sensor.Phase
import com.netprotect.app.sensor.PhoneSensors
import com.netprotect.app.sensor.Sample
import com.netprotect.app.sensor.SensorService
import com.netprotect.app.sensor.SensorSource
import com.netprotect.app.sensor.SensorStatus
import com.netprotect.app.sensor.SensorWish
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sin

/** A sensor the test can knock on: 100 readings a second of a still phone, with what is asked added. */
private class MadeUpSensor : SensorSource {
    override val hasGyroscope = true
    private val strength = AtomicInteger()
    private var handler: Handler? = null

    /** One short impact of this many m/s². */
    fun hit(peak: Int) = strength.set(peak)

    override fun start(handler: Handler, reading: (Sample) -> Unit): Boolean {
        this.handler = handler
        var tick = 0
        var peak = 0
        handler.post(object : Runnable {
            override fun run() {
                strength.getAndSet(0).takeIf { it > 0 }?.let { peak = it; tick = 0 }
                val shake = if (tick < 5) (peak * sin(tick * 2.0 + 1)).toFloat() else 0f
                tick++
                reading(Sample(SystemClock.elapsedRealtime(), shake, 0f, 9.81f))
                handler.postDelayed(this, 10)
            }
        })
        return true
    }

    override fun stop() {
        handler?.removeCallbacksAndMessages(null)
    }
}

/** Needs the Firebase emulators. The app is a paired sensor phone with a made-up sensor. */
class SensorFlowTest {
    private val permissions = buildList {
        add(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }

    @get:Rule(order = 0)
    val granted: GrantPermissionRule = GrantPermissionRule.grant(*permissions.toTypedArray())

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val sensor = MadeUpSensor()

    @get:Rule(order = 1)
    val clean = object : ExternalResource() {
        override fun before() {
            createBackend(context).auth.signOut()
            SafetyCheck(context).done = true
            SensorWish(context).wanted = false
            SensorWish(context).baseline = null
            SensorService.sources = { sensor }
            SensorService.calibrationMs = 3_000
        }
    }

    @get:Rule(order = 2)
    val compose = createAndroidComposeRule<MainActivity>()

    @After
    fun useTheRealSensor() {
        shell("input keyevent KEYCODE_WAKEUP")
        SensorService.stop(context)
        SensorWish(context).wanted = false
        SensorService.sources = ::PhoneSensors
        SensorService.calibrationMs = com.netprotect.app.sensor.CALIBRATION_MS
    }

    private fun shell(command: String) {
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command).close()
    }

    private fun until(what: String, seconds: Int = 40, done: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000
        while (!done()) {
            assertTrue("Never happened: $what", System.currentTimeMillis() < end)
            Thread.sleep(250)
        }
    }

    @Test
    fun knocksReachTheOwnerAlsoWithTheScreenOff() {
        val email = "sensor${System.currentTimeMillis()}@example.com"
        val owner = OtherPhone(context, "sensor-owner")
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
        compose.tap("Front door")
        compose.tap("Vibration sensor")
        compose.tap("Join")
        compose.tap("Start listening")
        compose.waitFor("Listening")

        val database = owner.backend.db
        val deviceId = createBackend(context).auth.currentUser!!.uid.removePrefix("device_")
        val device = database.document("households/$household/devices/$deviceId")
        fun types() = await(database.collection("households/$household/events").get(Source.SERVER)).documents
            .mapNotNull { it.getString("type") }.sorted()
        fun alertRank() = await(device.get(Source.SERVER)).getLong("lastMovementRank")
        until("the owner sees it listening") {
            (await(device.get(Source.SERVER)).get("health") as? Map<*, *>)?.get("detection") == "on"
        }

        // Guided setup hears a knock, and tells nobody.
        compose.tap("Guided setup")
        compose.waitFor("Recognised 0 of 3")
        sensor.hit(3)
        compose.waitFor("Recognised 1 of 3")
        assertEquals(emptyList<String>(), types())
        compose.tap("Leave setup")
        Thread.sleep(4_000) // The same kind of event waits 3 seconds.

        sensor.hit(3)
        until("the knock reaches the server") { types() == listOf("knock") }
        until("the owner is alerted") { alertRank() == 0L }

        shell("input keyevent KEYCODE_SLEEP")
        Thread.sleep(3_000)
        sensor.hit(20)
        until("a strong impact arrives with the screen off") { types() == listOf("forced_entry", "knock") }
        until("it is told although an alert just went") { alertRank() == 2L }

        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        Thread.sleep(2_000)
        compose.tap("Stop listening")
        compose.waitFor("Start listening")
        assertEquals(Phase.Off, SensorStatus.current.value.phase)
    }

    @Test
    fun thisPhonesOwnSensorGivesReadings() {
        SensorService.sources = ::PhoneSensors
        SensorService.start(context)
        until("readings arrive") { SensorStatus.current.value.readingsPerSecond > 20 }
    }
}
