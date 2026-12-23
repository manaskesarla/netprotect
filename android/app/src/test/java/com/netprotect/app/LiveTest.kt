package com.netprotect.app

import com.netprotect.app.health.HealthState
import com.netprotect.app.live.Quality
import com.netprotect.app.live.STALE_MS
import com.netprotect.app.live.isFresh
import com.netprotect.app.live.retryDelayMs
import com.netprotect.app.live.sentQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTest {
    @Test
    fun retriesAfter1248SecondsThenStops() {
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, null), (0..4).map(::retryDelayMs))
    }

    @Test
    fun anOldPictureIsNeverLive() {
        assertFalse(isFresh(0, 100))
        assertTrue(isFresh(1_000, 999 + STALE_MS))
        assertFalse(isFresh(1_000, 1_000 + STALE_MS))
    }

    @Test
    fun aWarmPhoneSendsTheLowestQuality() {
        assertEquals(Quality.Single, sentQuality(Quality.Single, HealthState.Normal))
        assertEquals(Quality.Grid, sentQuality(Quality.Single, HealthState.Warm))
        assertEquals(Quality.Grid, sentQuality(Quality.Single, HealthState.Hot))
    }
}
