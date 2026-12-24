package com.netprotect.app

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.WebViewFeature
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.Source
import com.netprotect.app.house.HouseStore
import com.netprotect.app.house.PageMessage
import com.netprotect.app.house.pageMessage
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Needs the Firebase emulators. The owner draws in the app, and the plan is saved and shared. */
class HouseFlowTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @get:Rule(order = 0)
    val clean = object : ExternalResource() {
        override fun before() {
            createBackend(context).auth.signOut()
            HouseStore(context).clear()
        }

        override fun after() {
            createBackend(context).auth.signOut()
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun onlyExpectedMessagesAboutThisHouseholdAreAccepted() {
        val plan = """{"version":1,"householdId":"home_a","wallHeight":2.5,"rooms":[],"openings":[],"obstacles":[]}"""
        fun save(of: String, placements: String = "[]") = JSONObject().put("type", "save").put("ready", false)
            .put("plan", of).put("placements", placements).toString()
        assertEquals(PageMessage.Save(plan, false, "[]"), pageMessage(save(plan), "home_a"))
        assertNull(pageMessage(save(plan, "{}"), "home_a"))
        assertNull(pageMessage(save(plan, "[{}]"), "home_a"))
        assertEquals(PageMessage.Ready, pageMessage("""{"type":"ready"}""", "home_a"))
        assertNull(pageMessage(save(plan), "home_b"))
        assertNull(pageMessage(save("{}"), "home_a"))
        assertNull(pageMessage(save(plan.replace("[]", "1")), "home_a"))
        assertNull(pageMessage("""{"type":"run"}""", "home_a"))
        assertEquals(PageMessage.Watch, pageMessage("""{"type":"watch"}""", "home_a"))
        assertNull(pageMessage("""{"type":"fog","memory":"[]"}""", "home_a"))
        assertEquals(PageMessage.Weakest("""{"routes":[]}"""), pageMessage("""{"type":"weakest","result":"{\"routes\":[]}"}""", "home_a"))
        assertNull(pageMessage("""{"type":"weakest","result":"{}"}""", "home_a"))
        assertNull(pageMessage("not json", "home_a"))
    }

    private fun webView(view: View): WebView? = when (view) {
        is WebView -> view
        is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { webView(view.getChildAt(it)) }
        else -> null
    }

    private fun js(script: String): String {
        val done = CountDownLatch(1)
        var result = "null"
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val page = webView(compose.activity.window.decorView)
            if (page == null) done.countDown() else page.evaluateJavascript(script) { result = it; done.countDown() }
        }
        assertTrue(done.await(10, TimeUnit.SECONDS))
        return result
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 30_000
        while (!done()) {
            assertTrue("Never happened: $what", System.currentTimeMillis() < end)
            Thread.sleep(250)
            // The screen's own delays run on the test's clock, which stands still while this waits.
            compose.mainClock.advanceTimeBy(250)
        }
    }

    private fun click(id: String) = js("document.getElementById('$id').click()")
    private fun pageReady() = until("the page loads its plan") { js("document.body.dataset.ready === 'true'") == "true" }

    @Test
    fun theExampleHomeRunsWithoutSigningIn() {
        compose.tap("See an example home")
        pageReady()
        fun sim(text: String) = js("document.getElementById('sim').textContent.includes('$text')") == "true"
        assertTrue(sim("Example home (made up)"))
        fun press(name: String) = js("[...document.querySelectorAll('#sim button')].find((b) => b.textContent === '$name').click()")
        press("Fix this route")
        until("the fix is compared with the current layout") { sim("Weakest path score") }
        press("Use this layout")
        until("the example takes the new layout") { sim("now uses the new layout") }
        assertNull(HouseStore(context).read("home_01"))
    }

    @Test
    fun theOwnerDrawsAHouseThatIsSavedAndShared() {
        assumeTrue("This WebView is too old", WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER))
        val email = "house${System.currentTimeMillis()}@example.com"
        val app = createBackend(context)
        val user = await(app.auth.createUserWithEmailAndPassword(email, "correct-horse")).user!!
        await(user.sendEmailVerification())
        Inbox.open(Inbox.link(email, "VERIFY_EMAIL"))
        await(user.reload())
        await(user.getIdToken(true))
        val household = (await(app.functions.getHttpsCallable("createHousehold").call(mapOf("name" to "Home")))
            .getData() as Map<*, *>)["householdId"] as String

        // A camera phone, as the pairing functions would record it.
        val code = (await(app.functions.getHttpsCallable("createPairingCode").call()).getData() as Map<*, *>)["code"] as String
        val cameraPhone = OtherPhone(context, "house-camera")
        val joined = cameraPhone.call(
            "redeemPairingCode",
            mapOf("code" to code, "installationId" to "house-installation", "name" to "Hall phone", "role" to "camera"),
        )
        val camera = joined["deviceId"] as String
        await(cameraPhone.auth.signInWithCustomToken(joined["token"] as String))
        fun report(recording: Boolean) = await(
            cameraPhone.backend.db.document("households/$household/devices/$camera").update(
                mapOf(
                    "status" to "online", "lastSeenAt" to FieldValue.serverTimestamp(),
                    "health" to mapOf("version" to 1, "deviceId" to camera, "recording" to recording, "healthState" to "normal"),
                ),
            ),
        )
        val placeButton = "[...document.querySelectorAll('button')].find((b) => b.textContent === 'Place Hall phone')"
        compose.tap("Use as viewer")
        compose.tap("House plan")
        pageReady()
        click("closeHelp")
        click("menu")
        click("example")
        val store = HouseStore(context)
        until("the plan is saved on the phone") { store.read(household)?.ready == true }
        assertEquals(2, JSONObject(store.read(household)!!.plan).getJSONArray("rooms").length())

        // Another of the owner's phones sees it.
        val other = OtherPhone(context, "house-owner")
        await(other.auth.signInWithEmailAndPassword(email, "correct-horse"))
        val shared = other.backend.db.document("households/$household/private/house")
        until("the plan reaches the household") {
            await(shared.get(Source.SERVER)).getString("plan") == store.read(household)!!.plan
        }

        // The page can't reach anything outside the app.
        js("window.reached = 'waiting'; fetch('https://example.com').then(() => reached = 'yes', () => reached = 'no')")
        until("the outside request is refused") { js("window.reached") == "\"no\"" }

        // A paired camera can be placed, and the map says how much it sees.
        click("cameras")
        until("the paired camera is offered") { js("$placeButton !== undefined") == "true" }
        js("$placeButton.click()")
        until("its position is saved") { store.read(household)!!.placements?.contains(camera) == true }
        until("coverage is shown") { js("/\\d+% of the open floor/.test(document.getElementById('cameraPanel').textContent)") == "true" }
        until("the position reaches the household") {
            await(shared.get(Source.SERVER)).getString("placements") == store.read(household)!!.placements
        }

        click("show3dCameras")
        assertEquals("\"\"", js("document.getElementById('message').textContent"))
        assertEquals("1", js("document.querySelectorAll('#house canvas').length"))

        // The fog follows the camera's own reports.
        click("back2d")
        click("leaveCameras")
        click("fog")
        fun panel(text: String) = js("document.getElementById('fogPanel').textContent.includes('$text')") == "true"
        until("the silent camera counts as stopped") { panel("Hall phone: stopped") }
        report(recording = true)
        until("its report makes it work") { panel("Hall phone: working") }
        until("what it sees is kept") { store.readFog(household)?.contains(camera) == true }
        report(recording = false)
        until("fog starts where it was looking") { panel("Hall phone: stopped, not recording") && panel("last seen") }
        click("leaveFog")

        // The weakest path is worked out in the page, and only the owner can read the result.
        click("weakest")
        fun route(text: String) = js("document.getElementById('pathPanel').textContent.includes('$text')") == "true"
        until("it asks for a room to protect") { route("Choose a room to protect") }
        js("[...document.querySelectorAll('#pathPanel label')].find((l) => l.textContent === 'Bedroom').querySelector('input').click()")
        until("a score is shown") { route("out of 100") && route("does not guarantee safety") }
        val weakest = other.backend.db.document("households/$household/private/weakest")
        until("the result reaches the household") {
            await(weakest.get(Source.SERVER)).getString("result") == store.readWeakest(household)
        }
        assertEquals(1, JSONObject(store.readWeakest(household)!!).getJSONArray("routes").length())
        js("[...document.querySelectorAll('#pathPanel button')].find((b) => b.textContent === 'Simulate').click()")
        until("the route is simulated") { js("document.querySelectorAll('#sim canvas').length") == "1" }
        js("[...document.querySelectorAll('#sim button')].find((b) => b.textContent === 'Close').click()")
        click("leavePath")

        // A phone without its own copy gets the household's.
        compose.tap("Back")
        store.clear()
        compose.tap("House plan")
        pageReady()
        assertEquals(2, JSONObject(store.read(household)!!.plan).getJSONArray("rooms").length())
        click("weakest")
        until("the kept result comes back") {
            js("document.getElementById('pathPanel').textContent.includes('out of 100')") == "true"
        }
    }
}
