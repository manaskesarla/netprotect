package com.netprotect.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString

@OptIn(ExperimentalTestApi::class)
fun ComposeTestRule.waitFor(text: String, substring: Boolean = false) = try {
    waitUntilAtLeastOneExists(hasText(text, substring = substring), 30_000)
} catch (e: ComposeTimeoutException) {
    throw AssertionError("Never saw \"$text\". On screen:\n${onRoot().printToString()}", e)
}

fun ComposeTestRule.tap(text: String) {
    waitFor(text)
    // A button is disabled while the app is still busy, and a tap on it would be lost.
    waitUntil(30_000) { onAllNodes(hasText(text) and hasClickAction() and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
    val node = onNode(hasText(text) and hasClickAction()) // Some titles share a button's words.
    // Screens taller than a small phone scroll; the start screen and dialogs don't.
    runCatching { node.performScrollTo() }
    // The click action, not a touch: the keyboard may still be sliding the button.
    node.performSemanticsAction(SemanticsActions.OnClick)
    waitForIdle()
}

fun ComposeTestRule.type(label: String, value: String) {
    waitFor(label)
    val field = onNode(hasText(label) and hasSetTextAction())
    runCatching { field.performScrollTo() }
    field.performTextInput(value)
}
