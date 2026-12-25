package com.netprotect.app

import android.Manifest
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.google.firebase.Timestamp
import com.google.firebase.firestore.Source
import com.netprotect.app.blackbox.Finder
import com.netprotect.app.blackbox.Identity
import com.netprotect.app.blackbox.Keeper
import com.netprotect.app.blackbox.Membership
import com.netprotect.app.blackbox.NsdFinder
import com.netprotect.app.blackbox.Peers
import com.netprotect.app.blackbox.Protecting
import com.netprotect.app.blackbox.announceSaved
import com.netprotect.app.blackbox.send
import com.netprotect.app.blackbox.toVideo
import com.netprotect.app.health.SafetyCheck
import com.netprotect.app.recording.RecordingStore
import com.netprotect.app.recording.RecordingWish
import com.netprotect.app.sensor.PhoneSensors
import com.netprotect.app.sensor.Sample
import com.netprotect.app.sensor.SensorSource
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.Date
import kotlin.concurrent.thread

/** A motion sensor lying still until the test picks it up. */
private class Phone : SensorSource {
    override val hasGyroscope = false
    @Volatile var lifted = false
    private var handler: Handler? = null

    override fun start(handler: Handler, reading: (Sample) -> Unit): Boolean {
        this.handler = handler
        handler.post(object : Runnable {
            override fun run() {
                reading(Sample(SystemClock.elapsedRealtime(), if (lifted) 6f else 0f, 0f, 9.81f))
                handler.postDelayed(this, 20)
            }
        })
        return true
    }

    override fun stop() {
        handler?.removeCallbacksAndMessages(null)
    }
}

/** The Wi-Fi between the two phones, which the test can cut. */
private class Wire(private val to: Int) {
    private val server = ServerSocket(0)
    private val sockets = Collections.synchronizedList(mutableListOf<Socket>())
    @Volatile private var cut = false
    val address = InetSocketAddress("127.0.0.1", server.localPort)

    init {
        thread {
            while (!server.isClosed) {
                val near = runCatching { server.accept() }.getOrNull() ?: break
                if (cut) {
                    near.close()
                    continue
                }
                val far = Socket("127.0.0.1", to)
                sockets += listOf(near, far)
                thread { runCatching { near.inputStream.copyTo(far.outputStream) }; runCatching { far.close() } }
                thread { runCatching { far.inputStream.copyTo(near.outputStream) }; runCatching { near.close() } }
            }
        }
    }

    fun cut() {
        cut = true
        synchronized(sockets) { sockets.forEach { runCatching { it.close() } } }
    }

    fun close() {
        cut()
        server.close()
    }
}

/**
 * Needs the Firebase emulators. The app is a recording camera phone. The test is a second paired
 * phone that stores the copy, with its own sign-in and certificate, and also plays the owner.
 */
class BlackBoxFlowTest {
    private val permissions = buildList {
        add(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }

    @get:Rule(order = 0)
    val granted: GrantPermissionRule = GrantPermissionRule.grant(*permissions.toTypedArray())

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val phone = Phone()
    @Volatile private var wire: Wire? = null
    @Volatile private var storingId = ""

    @get:Rule(order = 1)
    val clean = object : ExternalResource() {
        override fun before() {
            createBackend(context).auth.signOut()
            context.getSharedPreferences("pairing", 0).edit().clear().commit()
            RecordingStore.open(context).deleteAll()
            RecordingWish(context).wanted = false
            RecordingWish(context).stoppedForHeat = false
            SafetyCheck(context).done = true
            Protecting.sources = { phone }
            Protecting.finders = {
                object : Finder {
                    override fun found() = wire?.let { mapOf(storingId to it.address) }.orEmpty()
                }
            }
        }
    }

    @get:Rule(order = 2)
    val compose = createAndroidComposeRule<MainActivity>()

    @After
    fun useTheRealThings() {
        wire?.close()
        Protecting.sources = ::PhoneSensors
        Protecting.finders = { NsdFinder(it, search = true) }
    }

    @Before
    fun skipWhereTheEncoderIsBroken() {
        assumeFalse(Build.VERSION.SDK_INT < 26 && Build.FINGERPRINT.contains("generic"))
    }

    private fun until(what: String, seconds: Int = 60, done: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000
        while (!done()) {
            assertTrue("Never happened: $what", System.currentTimeMillis() < end)
            Thread.sleep(500)
        }
    }

    /** Network service discovery, between two finders on this one device. */
    @Test
    fun aPhoneThatAnnouncesItselfIsFound() {
        val announcing = NsdFinder(context, search = false)
        val searching = NsdFinder(context, search = true)
        try {
            announcing.announce("dev_found", 45_678)
            until("the service is found") { searching.found()["dev_found"]?.port == 45_678 }
        } finally {
            searching.close()
            announcing.close()
        }
    }

    @Test
    fun theLastSecondsSurviveTheCameraAndOnlyTheOwnerCanWatch() {
        val email = "box${System.currentTimeMillis()}@example.com"
        val owner = OtherPhone(context, "box-owner")
        val user = await(owner.auth.createUserWithEmailAndPassword(email, "correct-horse")).user!!
        await(user.sendEmailVerification())
        Inbox.open(Inbox.link(email, "VERIFY_EMAIL"))
        await(user.reload())
        await(user.getIdToken(true))
        val household = owner.call("createHousehold", mapOf("name" to "Home"))["householdId"] as String

        // The storing phone.
        val other = OtherPhone(context, "box-keeper")
        val reply = other.call(
            "redeemPairingCode",
            mapOf(
                "code" to owner.call("createPairingCode")["code"] as String,
                "installationId" to "test-keeper-${System.currentTimeMillis()}",
                "name" to "Kitchen", "role" to "vibration",
            ),
        )
        await(other.auth.signInWithCustomToken(reply["token"] as String))
        storingId = reply["deviceId"] as String
        val identity = Identity("test-keeper")
        val peers = Peers(other.backend, household, storingId).apply { start(identity.fingerprint, 5) }
        val saved = Collections.synchronizedList(mutableListOf<File>())
        val folder = File(context.cacheDir, "keeper").apply { deleteRecursively() }
        val keeper = Keeper(
            identity, peers, object : Finder { override fun found() = emptyMap<String, InetSocketAddress>() },
            storingId, folder, hasNetwork = { true },
            save = {
                announceSaved(other.backend, Membership(household, storingId), it)
                saved += it.file
            },
        ).apply { start() }

        compose.tap("Use as camera")
        compose.tap("Type code instead")
        compose.type("8-character code", owner.call("createPairingCode")["code"] as String)
        compose.tap("Continue")
        compose.tap("Hallway")
        compose.tap("Join")

        val database = owner.backend.db
        fun events() = await(database.collection("households/$household/events").get(Source.SERVER)).documents
            .filter { it.getString("type") == "tamper" }

        // A stranger on the same network is turned away.
        assertThrows(Exception::class.java) {
            Identity("test-stranger").connect(InetSocketAddress("127.0.0.1", keeper.port), identity.fingerprint, 3_000)
                .use { it.outputStream.write(3); it.outputStream.flush(); check(it.inputStream.read() >= 0) }
        }

        // A normal Stop raises nothing.
        wire = Wire(keeper.port)
        compose.tap("Start recording")
        compose.waitFor("Protected: another phone has the last 30 seconds.")
        Thread.sleep(5_000)
        compose.tap("Stop")
        compose.tap("Stop recording")
        compose.waitFor("Start recording")
        Thread.sleep(18_000)
        assertEquals(0, events().size)

        // Lifted: the copy is saved and the owner told at once.
        compose.tap("Start recording")
        compose.waitFor("Protected: another phone has the last 30 seconds.")
        Thread.sleep(17_000) // Longer than the time allowed to put the phone in place.
        // While the owner says it is being moved, lifting it raises nothing.
        val cameraId = createBackend(context).auth.currentUser!!.uid.removePrefix("device_")
        fun moving(forMs: Long) = await(
            database.document("households/$household/devices/$cameraId")
                .update("movingUntil", Timestamp(Date(System.currentTimeMillis() + forMs))),
        )
        moving(5 * 60_000)
        Thread.sleep(3_000)
        phone.lifted = true
        Thread.sleep(5_000)
        assertEquals(0, saved.size)
        phone.lifted = false
        moving(-1_000)
        Thread.sleep(3_000)

        phone.lifted = true
        until("a copy is saved for the lifted phone") { saved.size == 1 }
        until("the event arrives") { events().size == 1 }
        assertEquals("moved", events().single().getString("reason"))
        phone.lifted = false

        // Then the camera is gone without a word.
        Thread.sleep(3_000)
        wire!!.cut()
        compose.waitFor("Not protected.", substring = true)
        until("a newer copy is saved") { saved.size == 2 }
        until("the second event arrives") { events().size == 2 }
        // The owner has only just been told, so this one is listed quietly.
        assertEquals(1, events().count { it.getBoolean("quiet") == true })

        val file = saved.last()
        val clipId = file.name.removeSuffix(".bin")
        val sealed = file.readBytes()
        runBlocking { send(other.backend, household, clipId, file) }

        val sessionId = clipId.removePrefix("clip_").substringBeforeLast('_')
        val key = "households/$household/keys/$sessionId"
        assertThrows(Exception::class.java) { await(other.backend.db.document(key).get(Source.SERVER)) }

        // The owner watches it.
        val downloaded = File(context.cacheDir, "owner.bin")
        await(owner.backend.storage.reference.child("households/$household/clips/$clipId.bin").getFile(downloaded))
        assertTrue(sealed.contentEquals(downloaded.readBytes()))
        val hex = await(database.document(key).get(Source.SERVER)).getString("key")!!
        val video = File(context.cacheDir, "owner.mp4")
        toVideo(downloaded.readBytes(), { hex.chunked(2).map { b -> b.toInt(16).toByte() }.toByteArray() }, video)
        val length = MediaMetadataRetriever().run {
            setDataSource(video.path)
            extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong().also { release() }
        }
        assertTrue("Only $length ms", length in 10_000L..31_000L)

        compose.tap("Stop")
        compose.tap("Stop recording")
        compose.waitFor("Start recording")
        keeper.close()
        peers.close()
    }
}
