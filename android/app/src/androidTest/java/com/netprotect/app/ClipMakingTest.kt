package com.netprotect.app

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.netprotect.app.clips.ClipMaker
import com.netprotect.app.clips.ClipRow
import com.netprotect.app.clips.Source
import com.netprotect.app.clips.durationMsOf
import com.netprotect.app.clips.join
import com.netprotect.app.detect.Change
import com.netprotect.app.detect.Visit
import com.netprotect.app.recording.RecordingDatabase
import com.netprotect.app.recording.RecordingStore
import com.netprotect.app.recording.Segment
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** Cuts clips from small generated videos, laid out like back-to-back recording files. */
class ClipMakingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val root = File(context.cacheDir, "clip-test")
    private val recordings = File(root, "recordings")
    private val clips = File(root, "clips")
    private val database = Room.inMemoryDatabaseBuilder(context, RecordingDatabase::class.java).build()
    private var free = Long.MAX_VALUE

    /** Ten-second files starting at this clock time. */
    private val start = System.currentTimeMillis() - 60_000

    private val store by lazy {
        RecordingStore(recordings, database.segments(), reserveBytes = 1, freeBytes = { free })
    }
    private val made = mutableListOf<ClipRow>()
    private val maker by lazy { ClipMaker(clips, store, database.clips(), made::add) }

    @Before
    fun clear() {
        root.deleteRecursively()
        clips.mkdirs()
    }

    @After
    fun close() {
        database.close()
        root.deleteRecursively()
    }

    private fun record(number: Int, asset: String = "segment$number.mp4"): File {
        val from = start + (number - 1) * 10_000
        val file = File(recordings.apply { mkdirs() }, RecordingStore.fileName(from, ".mp4"))
        instrumentation.context.assets.open(asset).use { input -> file.outputStream().use(input::copyTo) }
        store.add(Segment(file.name, from, from + 10_000, file.length(), 320, 240))
        return file
    }

    private fun sources(vararg files: File) = files.map { Source(it, RecordingStore.startTimeOf(it.name)!!) }

    private fun assertNear(expected: Long, actual: Long, within: Long = 1_100) =
        assertTrue("Expected about $expected, was $actual", kotlin.math.abs(expected - actual) <= within)

    @Test
    fun joinsAcrossFilesFromTheKeyframeBefore() {
        val out = File(root, "out.mp4")
        val joined = join(sources(record(1), record(2), record(3)), start + 7_500, start + 24_000, out)!!
        // Keyframes are a second apart, so the start moves back to 7 s.
        assertNear(start + 7_000, joined.startMs, within = 100)
        assertNear(start + 24_000, joined.endMs, within = 200)
        assertNear(17_000, durationMsOf(out)!!, within = 200)
    }

    @Test
    fun stopsBeforeAFileOfAnotherSize() {
        val out = File(root, "out.mp4")
        val joined = join(sources(record(1), record(2, "segment-other.mp4")), start + 5_000, start + 20_000, out)!!
        assertNear(start + 10_000, joined.endMs, within = 200)
    }

    @Test
    fun thereIsNoClipWithoutFootage() {
        assertNull(join(sources(record(1)), start + 30_000, start + 40_000, File(root, "out.mp4")))
    }

    @Test
    fun aVisitBecomesAClipWithFiveSecondsEitherSide() {
        record(1)
        val visit = Visit("evt_abc", start + 9_000, 0.9f)
        maker.visit(Change.Started(visit))
        maker.make()
        assertTrue(made.isEmpty())

        record(2)
        maker.visit(Change.Ended(visit.copy(endedAtMs = start + 12_000)))
        maker.make()
        val clip = made.single()
        assertEquals("clip_abc_0", clip.clipId)
        assertNear(start + 4_000, clip.startedAtMs)
        assertNear(13_000, clip.durationMs)
        assertEquals(File(clips, "clip_abc_0.mp4").length(), clip.sizeBytes)
        assertTrue(clip.thumbBytes in 1..200_000)
        maker.make(stopped = true)
        assertEquals("Never made twice", 1, made.size)
    }

    @Test
    fun cleanupKeepsFootageAClipStillNeeds() {
        val first = record(1)
        val second = record(2)
        val third = record(3)
        maker.visit(Change.Started(Visit("evt_abc", start + 16_000, 0.9f)))
        free = 0 // Cleanup now wants every file it may delete.
        store.makeRoom()
        assertTrue("Not needed, so deleted", !first.exists())
        assertTrue("Needed by the visit", second.exists() && third.exists())

        free = Long.MAX_VALUE
        maker.make(stopped = true)
        assertEquals(1, made.size)
        free = 0
        store.makeRoom()
        assertTrue("Free to delete once the clip exists", !second.exists() && !third.exists())
    }
}
