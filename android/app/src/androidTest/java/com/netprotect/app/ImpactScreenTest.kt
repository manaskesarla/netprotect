package com.netprotect.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextReplacement
import com.netprotect.app.impact.Impact
import org.junit.Rule
import org.junit.Test

class ImpactScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun showsTheDevicesAndWorksTheComparisonOutAgain() {
        compose.setContent { MaterialTheme { Impact(phones = 3, onLeave = {}) } }
        compose.onNodeWithText("Devices kept in use: 3").assertExists()
        compose.onNodeWithText("Price of one basic camera (US $)").performTextReplacement("100")
        compose.onNodeWithText("Power one device draws (watts)").performTextReplacement("0")
        compose.onNodeWithText("New basic cameras: $300.00").assertExists()
        compose.onNodeWithText("Old phones: $36.00").assertExists()
    }
}
