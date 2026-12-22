package com.netprotect.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.test.platform.app.InstrumentationRegistry
import com.netprotect.app.account.RESET_SENT
import org.json.JSONObject
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.net.URL

/** Needs the emulators running on the computer: `npm --prefix firebase run emulators`. */
@OptIn(ExperimentalTestApi::class)
class AccountFlowTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val email = "owner${System.currentTimeMillis()}@example.com"

    @Before
    fun startSignedOut() {
        createBackend(InstrumentationRegistry.getInstrumentation().targetContext).auth.signOut()
        compose.activityRule.scenario.recreate()
    }

    @Test
    fun signUpCreateHouseholdRestartSignOutResetPasswordSignInAndDelete() {
        tap("Use as viewer")
        tap("Create an account")
        type("Email", email)
        type("Password", "correct-horse")
        tap("Sign up")

        waitFor("Check your email")
        tap("I've verified")
        waitFor("Not verified yet. Open the link in the email we sent.")
        openVerificationLink()
        tap("I've verified")

        waitFor("Name your household")
        type("Name, such as Home", "Cabin")
        tap("Create")
        waitFor("No phones added yet.")

        compose.activityRule.scenario.recreate()
        waitFor("No phones added yet.")

        tap("Settings")
        tap("Sign out")
        tap("Yes, sign out")
        waitFor("Forgot password")
        compose.onNodeWithText("Cabin").assertDoesNotExist()

        type("Email", email)
        type("Password", "wrong-password")
        tap("Sign in")
        waitFor("The email or password is incorrect.")
        tap("Forgot password")
        waitFor(RESET_SENT)
        chooseNewPassword("battery-staple")
        compose.onNodeWithText("Show password").performClick()
        compose.onNodeWithText("wrong-password").performTextClearance()
        type("Password", "battery-staple")
        tap("Sign in")
        waitFor("No phones added yet.")

        tap("Settings")
        tap("Delete household")
        type("Your password", "battery-staple")
        type("Type Cabin to confirm", "Cabin")
        tap("Delete forever")
        waitFor("Name your household")
    }

    private fun waitFor(text: String) = try {
        compose.waitUntilAtLeastOneExists(hasText(text), 30_000)
    } catch (e: ComposeTimeoutException) {
        throw AssertionError("Never saw \"$text\". On screen:\n${compose.onRoot().printToString()}", e)
    }

    private fun tap(text: String) {
        waitFor(text)
        val node = compose.onNode(hasText(text) and hasClickAction()) // Some titles share a button's words.
        // Screens taller than a small phone scroll; the start screen and dialogs don't.
        runCatching { node.performScrollTo() }
        // The click action, not a touch: the keyboard may still be sliding the button.
        node.performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun type(label: String, value: String) {
        compose.onNodeWithText(label).performScrollTo().performTextInput(value)
    }

    /** Does what the owner would do with the email, using the Auth emulator's inbox. */
    private fun openVerificationLink() {
        URL(emailedLink("VERIFY_EMAIL")).readText()
    }

    private fun chooseNewPassword(password: String) {
        val link = URL(emailedLink("PASSWORD_RESET"))
        URL("$link&newPassword=$password").readText()
    }

    private fun emailedLink(kind: String): String {
        val host = BuildConfig.EMULATOR_HOST
        val inbox = URL("http://$host:9099/emulator/v1/projects/demo-netprotect/oobCodes").readText()
        val codes = JSONObject(inbox).getJSONArray("oobCodes")
        val link = (codes.length() - 1 downTo 0).map(codes::getJSONObject)
            .first { it.getString("email") == email && it.getString("requestType") == kind }
            .getString("oobLink")
        return link.replace("127.0.0.1", host).replace("localhost", host)
    }
}
