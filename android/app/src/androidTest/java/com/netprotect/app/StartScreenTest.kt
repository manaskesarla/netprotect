package com.netprotect.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test

class StartScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun bothButtonsRespond() {
        compose.onNodeWithText("Use as camera").performClick()
        compose.onNodeWithText("Camera mode is not built yet. Recording arrives in step 3.").assertIsDisplayed()
        compose.onNodeWithText("Back").performClick()

        compose.onNodeWithText("Use as viewer").performClick()
        compose.onNodeWithText("Back").assertIsDisplayed().performClick()
        compose.onNodeWithText("Use as camera").assertIsDisplayed()
    }
}
