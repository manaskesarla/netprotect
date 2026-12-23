package com.netprotect.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.netprotect.app.health.SafetyCheck
import org.junit.Rule
import org.junit.Test

class StartScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun cameraButtonRespondsAndReturns() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        createBackend(context).auth.signOut()
        SafetyCheck(context).done = true
        compose.setContent { NetProtectApp() }
        compose.onNodeWithText("Use as camera").performClick()
        compose.waitFor("Pair this phone")
        compose.onNodeWithText("Pair this phone").assertIsDisplayed()
        compose.onNodeWithText("Back").performClick()
        compose.onNodeWithText("Use as viewer").assertIsDisplayed()
    }
}
