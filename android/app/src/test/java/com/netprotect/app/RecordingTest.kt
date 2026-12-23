package com.netprotect.app

import com.netprotect.app.recording.RecordingEvent
import com.netprotect.app.recording.RecordingState
import com.netprotect.app.recording.RecordingStore
import com.netprotect.app.recording.RestartBudget
import com.netprotect.app.recording.Segment
import com.netprotect.app.recording.SegmentDao
import com.netprotect.app.recording.hoursThatFit
import com.netprotect.app.recording.nextState
import com.netprotect.app.recording.storageReserve
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FakeIndex : SegmentDao {
    private val rows = mutableMapOf<String, Segment>()
    override fun put(segment: Segment) { rows[segment.fileName] = segment }
    override fun all() = rows.values.sortedBy { it.startedAtMs }
    override fun oldestUnprotected() = all().firstOrNull { !it.isProtected }
    override fun totalBytes() = rows.values.sumOf { it.sizeBytes }
    override fun delete(fileName: String) { rows.remove(fileName) }
}

class RecordingTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val index = FakeIndex()

    private fun file(name: String, bytes: Int = 100) = File(temporary.root, name).apply { writeBytes(ByteArray(bytes)) }

    private fun segment(start: Long, isProtected: Boolean = false): Segment {
        val name = RecordingStore.fileName(start, ".mp4")
        file(name)
        return Segment(name, start, start + 10_000, 100, 1280, 720, isProtected).also(index::put)
    }

    @Test
    fun repeatedStartAndStopAreIgnored() {
        assertEquals(RecordingState.Starting, nextState(RecordingState.Idle, RecordingEvent.Start))
        assertNull(nextState(RecordingState.Starting, RecordingEvent.Start))
        assertNull(nextState(RecordingState.Recording, RecordingEvent.Start))
        assertNull(nextState(RecordingState.Stopping, RecordingEvent.Stop))
        assertNull(nextState(RecordingState.Stopping, RecordingEvent.Start))
        assertNull(nextState(RecordingState.Idle, RecordingEvent.Stop))
    }

    @Test
    fun anErrorCanBeStartedAgain() {
        assertEquals(RecordingState.Error, nextState(RecordingState.Recording, RecordingEvent.Fail))
        assertEquals(RecordingState.Starting, nextState(RecordingState.Error, RecordingEvent.Start))
    }

    @Test
    fun theReserveIsTwoGigabytesOrATenth() {
        assertEquals(2_000_000_000L, storageReserve(8_000_000_000L))
        assertEquals(6_400_000_000L, storageReserve(64_000_000_000L))
    }

    @Test
    fun hoursCountExistingFootageAsReusable() {
        // 1 Mbps is 450 MB an hour.
        assertEquals(2.0, hoursThatFit(1_000_000_000, 400_000_000, 500_000_000), 0.001)
        assertEquals(0.0, hoursThatFit(100, 0, 500), 0.0)
    }

    @Test
    fun oldestUnprotectedFootageIsDeletedFirst() {
        val kept = segment(1_000, isProtected = true)
        val old = segment(2_000)
        val newer = segment(3_000)
        var free = 850L
        val store = RecordingStore(temporary.root, index, reserveBytes = 900, freeBytes = { free.also { free += 100 } })

        assertTrue(store.makeRoom())
        assertFalse(File(temporary.root, old.fileName).exists())
        assertEquals(listOf(kept, newer), index.all())
    }

    @Test
    fun recordingStopsWhenDeletingCannotFreeEnough() {
        segment(1_000, isProtected = true)
        segment(2_000)
        val store = RecordingStore(temporary.root, index, reserveBytes = 900, freeBytes = { 0 })
        assertFalse(store.makeRoom())
        assertEquals(1, index.all().size)
    }

    @Test
    fun repairRemovesHalfWrittenFilesAndFixesTheIndex() {
        val good = segment(1_000)
        val lost = segment(2_000).also { File(temporary.root, it.fileName).delete() }
        file("seg_3000.part")
        file("seg_4000.mp4") // Finished, but the app stopped before indexing it.
        file("seg_5000.mp4") // Unreadable.
        val store = RecordingStore(temporary.root, index, 0, { 0L }) { if (it.name == "seg_5000.mp4") null else 9_000L }
        store.repair()

        assertEquals(listOf(good.fileName, "seg_4000.mp4"), index.all().map { it.fileName })
        assertEquals(13_000L, index.all().last().endedAtMs)
        assertEquals(setOf(good.fileName, "seg_4000.mp4"), temporary.root.list()!!.toSet())
        assertFalse(lost.fileName in temporary.root.list()!!)
        assertEquals(2, store.count())
    }

    @Test
    fun restartsAreLimitedWithinAMinute() {
        val budget = RestartBudget()
        assertTrue((0L..2L).all { budget.allow(it) })
        assertFalse(budget.allow(59_000))
        assertTrue(budget.allow(61_000))
    }
}
