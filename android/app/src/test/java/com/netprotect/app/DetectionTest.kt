package com.netprotect.app

import com.netprotect.app.detect.Box
import com.netprotect.app.detect.Change
import com.netprotect.app.detect.CheckSchedule
import com.netprotect.app.detect.IDLE_CHECK_MS
import com.netprotect.app.detect.Motion
import com.netprotect.app.detect.MotionDetector
import com.netprotect.app.detect.Sensitivity
import com.netprotect.app.detect.VisitTracker
import com.netprotect.app.detect.toCameraBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DetectionTest {
    private fun picture(brightness: Int, bright: Int = 0) =
        ByteArray(1000) { (if (it < bright) 220 else brightness).toByte() }

    @Test
    fun motionIgnoresNoiseAndTinyChangesAndSpotsAWholePictureChange() {
        val motion = MotionDetector()
        assertEquals(Motion.None, motion.look(picture(80), 0.02))
        assertEquals(Motion.None, motion.look(picture(95), 0.02)) // Noise.
        assertEquals(Motion.None, motion.look(picture(80, bright = 10), 0.02)) // Tiny.
        assertEquals(Motion.Moved, motion.look(picture(80, bright = 100), 0.02))
        assertEquals(Motion.WholePicture, motion.look(picture(200), 0.02))
        // The background starts again, so the new light is normal.
        assertEquals(Motion.None, motion.look(picture(200), 0.02))
        assertEquals(Motion.None, motion.look(picture(200), 0.02))
    }

    @Test
    fun eachSensitivityHasItsDocumentedSettings() {
        assertEquals(
            listOf(0.65f to 0.04, 0.5f to 0.02, 0.4f to 0.01),
            Sensitivity.entries.map { it.confidence to it.motion },
        )
        assertEquals(Sensitivity.Normal, Sensitivity.of(null))
    }

    @Test
    fun anEmptyStillRoomRarelyRunsTheModel() {
        val schedule = CheckSchedule()
        var runs = 0
        for (now in 0L until 90_000L step 66) {
            if (schedule.due(now, { picture(80) }, Sensitivity.Normal, interested = false, slow = false)) {
                schedule.checked(now)
                runs++
            }
        }
        assertEquals(3, runs) // At the start and then every 30 seconds.
    }

    private fun runsAfterMotion(slow: Boolean): Int {
        val schedule = CheckSchedule()
        schedule.due(0, { picture(80) }, Sensitivity.Normal, false, slow)
        schedule.checked(0)
        var runs = 0
        for (now in 1_000L until 4_000L step 100) {
            if (schedule.due(now, { picture(80, bright = 100) }, Sensitivity.Normal, false, slow)) {
                schedule.checked(now)
                runs++
            }
        }
        return runs
    }

    @Test
    fun motionRunsTheModelTwiceASecondAndAHotPhoneHalfAsOften() {
        assertEquals(6, runsAfterMotion(slow = false))
        assertEquals(3, runsAfterMotion(slow = true))
    }

    @Test
    fun aSkippedCheckStaysDue() {
        val schedule = CheckSchedule()
        fun due(now: Long) = schedule.due(now, { picture(80) }, Sensitivity.Normal, false, false)
        assertTrue(due(0))
        assertTrue(due(100)) // The model was busy.
        schedule.checked(100)
        assertFalse(due(100 + IDLE_CHECK_MS - 1))
        assertTrue(due(100 + IDLE_CHECK_MS))
    }

    private var ids = 0
    private fun tracker() = VisitTracker { "evt_${++ids}" }

    @Test
    fun threeMatchesInFiveChecksStartOneVisit() {
        val tracker = tracker()
        assertNull(tracker.add(0, 0.6f))
        assertNull(tracker.add(500, null))
        assertNull(tracker.add(1_000, 0.7f))
        assertNull(tracker.add(1_500, null))
        val started = tracker.add(2_000, 0.55f) as Change.Started
        assertEquals(0L, started.visit.startedAtMs) // When first seen.
        assertEquals(0.7f, started.visit.confidence)
        assertEquals(0.9f, (tracker.add(2_500, 0.9f) as Change.Updated).visit.confidence)
        assertNull(tracker.add(3_000, 0.8f))
    }

    @Test
    fun oddSingleResultsNeverStartAVisit() {
        val tracker = tracker()
        (0..40).forEach { assertNull(tracker.add(it * 500L, if (it % 3 == 0) 0.9f else null)) }
        // Matches far apart don't add up either.
        (0..10).forEach { assertNull(tracker.add(100_000 + it * IDLE_CHECK_MS, 0.9f)) }
    }

    @Test
    fun aVisitEndsTenSecondsAfterThePersonWasLastSeen() {
        val tracker = tracker()
        (0..2).forEach { tracker.add(it * 500L, 0.8f) }
        assertNull(tracker.add(10_999, null))
        val ended = tracker.add(11_000, null) as Change.Ended
        assertEquals(1_000L, ended.visit.endedAtMs)
        assertFalse(tracker.interested)
        assertNull(tracker.finish())
        // The next visit is a new one.
        (0..1).forEach { tracker.add(20_000 + it * 500L, 0.8f) }
        assertEquals("evt_2", (tracker.add(21_000, 0.8f) as Change.Started).visit.id)
        assertEquals(21_000L, (tracker.finish() as Change.Ended).visit.endedAtMs)
    }

    @Test
    fun boxesAreTurnedBackIntoTheCameraPicture() {
        // Near the top left of the upright picture.
        val box = Box(0.1f, 0.2f, 0.3f, 0.6f)
        fun rounded(b: Box) = listOf(b.left, b.top, b.right, b.bottom).map { Math.round(it * 10) }
        assertEquals(listOf(1, 2, 3, 6), rounded(toCameraBox(box, 0)))
        assertEquals(listOf(2, 7, 6, 9), rounded(toCameraBox(box, 90)))
        assertEquals(listOf(7, 4, 9, 8), rounded(toCameraBox(box, 180)))
        assertEquals(listOf(4, 1, 8, 3), rounded(toCameraBox(box, 270)))
    }
}
