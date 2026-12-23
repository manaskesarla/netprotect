package com.netprotect.app.clips

import android.content.Context
import android.util.Log
import com.netprotect.app.detect.Change
import com.netprotect.app.recording.RecordingDatabase
import com.netprotect.app.recording.RecordingStore
import java.io.File
import java.util.concurrent.Executors

private const val TAG = "ClipMaker"
private const val GIVE_UP_MS = 3600_000L

/** Where this phone keeps its clips, in the app's private storage. */
fun clipFolder(context: Context) = File(context.filesDir, "clips").apply { mkdirs() }

/**
 * Turns person visits into clip files, using the recording files around them. Those are kept
 * until their clips are made and checked. Every method must run on [ClipMaker.thread].
 */
class ClipMaker(
    private val folder: File,
    private val store: RecordingStore,
    private val dao: ClipDao,
    private val made: (ClipRow) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    fun visit(change: Change) {
        val visit = change.visit
        when (change) {
            is Change.Started -> dao.start(WantRow(visit.id, visit.startedAtMs - PRE_ROLL_MS, null, 0))
            is Change.Ended -> visit.endedAtMs?.let { dao.end(visit.id, it + POST_ROLL_MS) }
            is Change.Updated -> Unit
        }
    }

    /**
     * Cuts whatever the finished files allow. [stopped] means no more are coming: recording
     * stopped, or this is the first run after it was interrupted.
     */
    fun make(stopped: Boolean = false) {
        dao.wants().forEach { work(it, stopped) }
        dao.clips().filter { it.startedAtMs + KEEP_CLIP_MS < now() }.forEach { old ->
            File(folder, "${old.clipId}.mp4").delete()
            File(folder, "${old.clipId}.jpg").delete()
            dao.delete(old.clipId)
        }
    }

    private fun work(row: WantRow, stopped: Boolean) {
        var current = row
        while (true) {
            val files = store.segments()
            val covered = files.maxOfOrNull { it.endedAtMs } ?: current.fromMs
            val toMs = current.toMs ?: covered.takeIf { stopped }
            val cut = nextCut(Want(current.fromMs, toMs, current.part), covered, stopped)
            if (cut == null) {
                if (stopped) dao.done(current.eventId)
                return
            }
            val inside = files.filter { it.endedAtMs > cut.fromMs && it.startedAtMs < cut.toMs }
            val joined = try {
                cutClip(current, inside.map { Source(File(store.folder, it.fileName), it.startedAtMs) }, cut)
            } catch (e: Exception) {
                Log.w(TAG, "Could not make a clip", e)
                // Usually a full phone, so try again later, but don't keep footage for ever.
                if (now() - current.fromMs > GIVE_UP_MS) dao.done(current.eventId)
                return
            }
            // The quality changed part way through: the next clip carries on from the next file.
            val later = joined?.let { done ->
                inside.firstOrNull { done.endMs < cut.toMs - 1_500 && it.startedAtMs >= done.endMs - 500 }
            }
            val rest = if (later != null) {
                Want(later.startedAtMs, toMs, current.part + 1)
            } else {
                cut.rest
            }
            if (rest == null) {
                dao.done(current.eventId)
                return
            }
            current = WantRow(current.eventId, rest.fromMs, rest.toMs, rest.part)
            dao.put(current)
        }
    }

    /** Writes the clip and its picture, and lists them only if the video opens. */
    private fun cutClip(want: WantRow, sources: List<Source>, cut: Cut): Joined? {
        if (sources.isEmpty()) return null
        val id = clipId(want.eventId, want.part)
        val partial = File(folder, "$id.part")
        val video = File(folder, "$id.mp4")
        val picture = File(folder, "$id.jpg")
        store.makeRoom()
        try {
            val joined = join(sources, cut.fromMs, cut.toMs, partial) ?: return null
            check(partial.renameTo(video)) { "The clip could not be saved" }
            val duration = checkNotNull(durationMsOf(video)) { "The clip does not open" }
            check(thumbnail(video, picture)) { "The clip has no picture" }
            val clip = ClipRow(id, want.eventId, joined.startMs, duration, video.length(), picture.length())
            dao.add(clip)
            made(clip)
            return joined
        } finally {
            partial.delete()
        }
    }

    companion object {
        /** One clip at a time, for the whole app. */
        val thread = Executors.newSingleThreadExecutor()

        fun run(context: Context, work: ClipMaker.() -> Unit) {
            val app = context.applicationContext
            thread.execute {
                try {
                    val maker = ClipMaker(
                        clipFolder(app),
                        RecordingStore.open(app),
                        RecordingDatabase.get(app).clips(),
                        made = { announce(app, it); queueUpload(app, it.clipId) },
                    )
                    maker.work()
                } catch (e: Exception) {
                    Log.w(TAG, "Clip work failed", e)
                }
            }
        }
    }
}
