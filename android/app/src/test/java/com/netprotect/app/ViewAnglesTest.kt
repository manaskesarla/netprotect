package com.netprotect.app

import com.netprotect.app.recording.ViewAngles
import com.netprotect.app.recording.viewAngles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ViewAnglesTest {
    @Test
    fun onlyTheMiddleOfASquarerSensorIsUsed() {
        // A 4:3 sensor, 6.4 by 4.8 mm, with a 4 mm lens: video uses 6.4 by 3.6 mm.
        assertEquals(ViewAngles(77.3, 48.5), viewAngles(6.4f, 4.8f, 4f, portrait = false))
        assertEquals(ViewAngles(48.5, 77.3), viewAngles(6.4f, 4.8f, 4f, portrait = true))
    }

    @Test
    fun aWiderSensorLosesItsSides() {
        assertEquals(ViewAngles(77.3, 48.5), viewAngles(7.2f, 3.6f, 4f, portrait = false))
    }

    @Test
    fun aPhoneThatDoesNotSayGivesNothing() {
        assertNull(viewAngles(0f, 4.8f, 4f, portrait = false))
        assertNull(viewAngles(6.4f, 4.8f, 0f, portrait = false))
    }
}
