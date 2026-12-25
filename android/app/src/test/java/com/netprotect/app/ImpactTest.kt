package com.netprotect.app

import com.netprotect.app.impact.Assumptions
import com.netprotect.app.impact.estimate
import org.junit.Assert.assertEquals
import org.junit.Test

class ImpactTest {
    @Test
    fun theSumsCanBeDoneByHand() {
        // 10 W for 1000 hours is 10 kWh. 730 hours a month, so 100 W for 10 months is 730 kWh.
        val result = estimate(3, Assumptions(cameraPrice = 40.0, accessoriesPerPhone = 10.0, wattsPerDevice = 100.0,
            centsPerKwh = 10.0, cloudPerMonth = 2.0, months = 10))
        assertEquals(73.0, result.electricityPerDevice, 1e-9)
        assertEquals(3 * (10.0 + 73.0) + 20.0, result.reuse, 1e-9)
        assertEquals(3 * (40.0 + 73.0), result.buying, 1e-9)
    }
}
