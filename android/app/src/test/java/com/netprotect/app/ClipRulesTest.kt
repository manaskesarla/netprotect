package com.netprotect.app

import com.netprotect.app.clips.Cut
import com.netprotect.app.clips.Want
import com.netprotect.app.clips.clipId
import com.netprotect.app.clips.nextCut
import com.netprotect.app.clips.periods
import com.netprotect.app.clips.videoState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClipRulesTest {
    @Test
    fun aShortVisitWaitsForItsLastFile() {
        val want = Want(5_000, 25_000, 0)
        assertNull(nextCut(want, coveredMs = 20_000, stopped = false))
        assertEquals(Cut(5_000, 25_000, null), nextCut(want, 30_000, false))
    }

    @Test
    fun stoppingCutsWhatThereIs() {
        assertEquals(Cut(5_000, 20_000, null), nextCut(Want(5_000, 25_000, 0), 20_000, true))
        assertNull(nextCut(Want(30_000, 45_000, 0), 20_000, true))
    }

    @Test
    fun aLongVisitIsCutIntoMinutesWhileItGoesOn() {
        assertNull(nextCut(Want(0, null, 0), 59_000, false))
        assertEquals(Cut(0, 60_000, Want(60_000, null, 1)), nextCut(Want(0, null, 0), 61_000, false))
        assertEquals(Cut(0, 60_000, Want(60_000, 90_000, 1)), nextCut(Want(0, 90_000, 0), 95_000, false))
        assertEquals(Cut(60_000, 90_000, null), nextCut(Want(60_000, 90_000, 1), 95_000, false))
    }

    @Test
    fun eachPartOfAnEventAlwaysHasTheSameName() {
        assertEquals("clip_ab12_0", clipId("evt_ab12", 0))
        assertEquals("clip_ab12_1", clipId("evt_ab12", 1))
    }

    @Test
    fun backToBackFilesJoinIntoOnePeriod() {
        val files = listOf(20_100L to 30_000L, 0L to 10_000L, 10_050L to 20_000L, 100_000L to 110_000L)
        assertEquals(listOf(0L to 30_000L, 100_000L to 110_000L), periods(files))
        assertEquals(listOf(100_000L to 110_000L), periods(files, limit = 1))
    }

    @Test
    fun theTimelineSaysWhyAVideoIsNotReady() {
        assertNull(videoState("uploaded", null))
        assertEquals("Waiting to upload", videoState("waiting", null))
        assertEquals("Uploading", videoState("uploading", null))
        assertEquals("Daily upload limit reached. The video is on the camera phone.", videoState("waiting", "daily_limit"))
    }
}
