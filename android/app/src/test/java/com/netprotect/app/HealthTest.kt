package com.netprotect.app

import com.netprotect.app.health.HealthReport
import com.netprotect.app.health.HealthState
import com.netprotect.app.health.HealthState.Hot
import com.netprotect.app.health.HealthState.Normal
import com.netprotect.app.health.HealthState.TooHot
import com.netprotect.app.health.HealthState.Unknown
import com.netprotect.app.health.HealthState.Warm
import com.netprotect.app.health.HealthTracker
import com.netprotect.app.health.HouseEvent
import com.netprotect.app.health.OFFLINE_AFTER_MS
import com.netprotect.app.health.REPORT_EVERY_MS
import com.netprotect.app.health.alertLines
import com.netprotect.app.health.batteryPercent
import com.netprotect.app.health.celsius
import com.netprotect.app.health.mayRestart
import com.netprotect.app.health.reportDue
import com.netprotect.app.health.summary
import com.netprotect.app.health.temperatureState
import com.netprotect.app.pairing.Phone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every temperature here is made up. No phone is heated to test this. */
class HealthTest {
    @Test
    fun eachLimitBelowOnAndAbove() {
        fun from(state: HealthState, vararg temperatures: Double) = temperatures.map { temperatureState(it, state) }
        assertEquals(listOf(Normal, Warm, Warm), from(Normal, 39.9, 40.0, 40.1))
        assertEquals(listOf(Warm, Hot, Hot), from(Normal, 42.9, 43.0, 43.1))
        assertEquals(listOf(Hot, TooHot, TooHot), from(Normal, 45.9, 46.0, 46.1))
    }

    @Test
    fun aStateIsLeftOnlyTwoDegreesBelowItsLimit() {
        assertEquals(Warm, temperatureState(38.1, Warm))
        assertEquals(Normal, temperatureState(38.0, Warm))
        assertEquals(Hot, temperatureState(41.1, Hot))
        assertEquals(Warm, temperatureState(41.0, Hot))
        assertEquals(TooHot, temperatureState(44.1, TooHot))
        assertEquals(Hot, temperatureState(44.0, TooHot))
    }

    @Test
    fun missingAndImpossibleValuesAreUnknown() {
        assertEquals(34.5, celsius(345)!!, 0.0)
        listOf(null, 0, -500, 2000).forEach { assertNull(celsius(it)) }
        assertNull(batteryPercent(-1, 100))
        assertNull(batteryPercent(50, 0))
        assertEquals(50, batteryPercent(100, 200))
        assertEquals(Unknown, HealthTracker().read(null, null, 0))
        assertEquals(Unknown, HealthTracker().read(null, Normal, 0))
    }

    @Test
    fun theMoreSeriousOfTemperatureAndAndroidWins() {
        assertEquals(Hot, HealthTracker().read(30.0, Hot, 0))
        assertEquals(TooHot, HealthTracker().read(47.0, Normal, 0))
        assertEquals(Warm, HealthTracker().read(null, Warm, 0))
    }

    @Test
    fun hoveringNearALimitDoesNotChangeTheState() {
        val tracker = HealthTracker()
        tracker.read(42.9, null, 0)
        assertEquals(Hot, tracker.read(43.1, null, 10_000))
        (2..20).forEach { assertEquals(Hot, tracker.read(if (it % 2 == 0) 42.9 else 43.1, null, it * 10_000L)) }
    }

    @Test
    fun coolingNeedsThreeReadingsTenSecondsApart() {
        val tracker = HealthTracker()
        tracker.read(44.0, null, 0)
        // Readings close together count once.
        listOf(2_000L, 4_000L, 6_000L).forEach { assertEquals(Hot, tracker.read(30.0, null, it)) }
        assertEquals(Hot, tracker.read(30.0, null, 12_000))
        assertEquals(Normal, tracker.read(30.0, null, 22_000))
    }

    @Test
    fun aWarmerOrMissingReadingStartsTheCountAgain() {
        val tracker = HealthTracker()
        tracker.read(44.0, null, 0)
        tracker.read(30.0, null, 10_000)
        tracker.read(30.0, null, 20_000)
        assertEquals(Hot, tracker.read(null, null, 30_000))
        assertEquals(Hot, tracker.read(30.0, null, 40_000))
        assertEquals(TooHot, tracker.read(46.0, null, 42_000))
    }

    @Test
    fun recordingRestartsOnlyBelow38() {
        assertFalse(mayRestart(Warm, 38.0))
        assertTrue(mayRestart(Normal, 37.9))
        assertFalse(mayRestart(TooHot, 30.0))
        assertTrue(mayRestart(Unknown, null))
    }

    @Test
    fun reportsGoEveryMinuteAndAtOnceForChangesButNeverInABurst() {
        assertTrue(reportDue(null, false))
        assertFalse(reportDue(REPORT_EVERY_MS - 1, false))
        assertTrue(reportDue(REPORT_EVERY_MS, false))
        assertTrue(reportDue(10_000, true))
        assertFalse(reportDue(9_999, true))
    }

    private val time = { ms: Long -> "t$ms" }
    private val healthy = HealthReport(80, true, 30.0, 10.0, true, Normal, false)
    private fun phone(health: HealthReport? = healthy, status: String = "online", seen: Long? = 1_000) =
        Phone("dev_a", "Hall", "camera", status, seen, health)

    private fun headline(phone: Phone, now: Long = 2_000) = summary(phone, now, time).headline

    @Test
    fun theOwnerSeesPlainWords() {
        assertEquals("Recording normally", headline(phone()))
        assertEquals("Connected, not recording", headline(phone(healthy.copy(recording = false))))
        assertEquals("Recording, temperature unknown", headline(phone(healthy.copy(state = Unknown))))
        assertEquals("Warm: video quality may drop soon", headline(phone(healthy.copy(state = Warm))))
        assertEquals("Hot: recording at lower quality", headline(phone(healthy.copy(state = Hot))))
        assertEquals(
            "Stopped: phone is too hot",
            headline(phone(healthy.copy(recording = false, stoppedForHeat = true), status = "overheated")),
        )
        assertEquals("Storage is almost full", headline(phone(healthy.copy(freeStorageGb = 0.4))))
        assertEquals("Battery low", headline(phone(healthy.copy(batteryPercent = 20, charging = false))))
        assertEquals("Recording normally", headline(phone(healthy.copy(batteryPercent = 20))))
        assertEquals(
            "Battery almost empty: may stop soon",
            headline(phone(healthy.copy(batteryPercent = 5, charging = false))),
        )
    }

    @Test
    fun aQuietPhoneIsOffline() {
        assertEquals("Recording normally", headline(phone(), 1_000 + OFFLINE_AFTER_MS))
        assertEquals("Offline since t1000", headline(phone(), 1_001 + OFFLINE_AFTER_MS))
        assertEquals("Offline since t1000", headline(phone(status = "offline")))
        assertEquals("Offline", headline(phone(seen = null)))
        assertEquals(
            "Stopped: phone is too hot. Offline since t1000",
            headline(phone(healthy.copy(stoppedForHeat = true), status = "offline")),
        )
    }

    @Test
    fun phonesThatGoOfflineTogetherMakeOneAlert() {
        val name = { id: String -> id }
        val events = listOf(
            HouseEvent("a", "offline", 1_000_000, null),
            HouseEvent("b", "offline", 1_030_000, null),
            HouseEvent("c", "low_battery", 500_000, null, 19),
            HouseEvent("a", "offline", 100_000, 200_000),
        )
        assertEquals(
            listOf(
                "t1030000: 2 phones went offline together. Check the home's power and internet.",
                "t500000: c battery was at 19%.",
                "t100000: a went offline. Back at t200000.",
            ),
            alertLines(events, name, time).map { it.text },
        )
    }
}
