package com.netprotect.app

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.test.platform.app.InstrumentationRegistry
import com.netprotect.app.account.RESET_SENT
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Needs the emulators running on the computer: `npm --prefix firebase run emulators`. */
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

    private fun waitFor(text: String) = compose.waitFor(text)
    private fun tap(text: String) = compose.tap(text)
    private fun type(label: String, value: String) = compose.type(label, value)

    private fun openVerificationLink() = Inbox.open(Inbox.link(email, "VERIFY_EMAIL"))

    private fun chooseNewPassword(password: String) =
        Inbox.open(Inbox.link(email, "PASSWORD_RESET") + "&newPassword=$password")
}
