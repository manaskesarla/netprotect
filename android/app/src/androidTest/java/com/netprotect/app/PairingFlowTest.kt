package com.netprotect.app

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.platform.app.InstrumentationRegistry
import com.netprotect.app.health.SafetyCheck
import com.netprotect.app.recording.RecordingStore
import com.netprotect.app.recording.RecordingWish
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource

/** Needs the emulators running on the computer: `npm --prefix firebase run emulators`. */
class PairingFlowTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val email = "pair${System.currentTimeMillis()}@example.com"

    /** Runs before the app opens, so it starts signed out whatever earlier tests left behind. */
    @get:Rule(order = 0)
    val clean = object : ExternalResource() {
        override fun before() {
            createBackend(context).auth.signOut()
            SafetyCheck(context).done = true
            RecordingStore.open(context).deleteAll() // A removed phone asks about any left over.
            RecordingWish(context).wanted = false
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private fun newOwner(): OtherPhone {
        val owner = OtherPhone(context, "owner")
        val user = await(owner.auth.createUserWithEmailAndPassword(email, "correct-horse")).user!!
        await(user.sendEmailVerification())
        Inbox.open(Inbox.link(email, "VERIFY_EMAIL"))
        await(user.reload())
        await(user.getIdToken(true))
        owner.call("createHousehold", mapOf("name" to "Home"))
        return owner
    }

    /** The app is the old phone; the test is the owner. */
    @Test
    fun aPhoneJoinsWithATypedCodeAndLeavesWhenRemoved() {
        val owner = newOwner()
        val code = owner.call("createPairingCode")["code"] as String

        compose.tap("Use as camera")
        compose.tap("Type code instead")
        compose.type("8-character code", "ABCDEFGH")
        compose.tap("Continue")
        compose.tap("Hallway")
        compose.tap("Join")
        compose.waitFor("That code is not valid.")

        compose.tap("Use a different code")
        compose.type("8-character code", code.lowercase())
        compose.tap("Continue")
        compose.tap("Kitchen")
        compose.tap("Join")
        compose.waitFor("Paired as camera")

        compose.activityRule.scenario.recreate()
        compose.waitFor("Paired as camera")

        val deviceId = createBackend(context).auth.currentUser!!.uid.removePrefix("device_")
        owner.call("removeDevice", mapOf("deviceId" to deviceId))
        compose.waitFor("The owner removed this phone from the household.")
        compose.tap("OK")
        compose.waitFor("Use as camera")
    }

    /** The app is the owner; the test is the old phone. */
    @Test
    fun theOwnerShowsACodeThenManagesThePhoneThatUsesIt() {
        newOwner()
        compose.tap("Use as viewer")
        compose.type("Email", email)
        compose.type("Password", "correct-horse")
        compose.tap("Sign in")
        compose.tap("Add phone")
        compose.waitFor("Or type this code")

        val typed = Regex("[A-Z2-9]{4} [A-Z2-9]{4}")
        val looksLikeCode = SemanticsMatcher("a pairing code") { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.any { typed.matches(it.text) } == true
        }
        val code = compose.onNode(looksLikeCode).fetchSemanticsNode().config[SemanticsProperties.Text].first().text
        OtherPhone(context, "camera").call(
            "redeemPairingCode",
            mapOf("code" to code, "installationId" to "test-installation-0001", "name" to "Attic", "role" to "camera"),
        )

        compose.tap("Done")
        compose.waitFor("Attic")
        compose.waitFor("Camera · Connected")

        compose.tap("Rename")
        compose.onNode(hasText("Attic") and hasSetTextAction()).performTextClearance()
        compose.onNode(hasSetTextAction()).performTextInput("Loft")
        compose.tap("Save")
        compose.waitFor("Loft")

        compose.tap("Details")
        compose.tap("I'm moving this phone")
        compose.waitFor("Movement alerts paused for", substring = true)

        compose.tap("Remove")
        compose.tap("Remove phone")
        compose.waitFor("No phones added yet.")
    }
}
