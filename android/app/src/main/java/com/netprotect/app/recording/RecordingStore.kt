package com.netprotect.app.recording

import android.content.Context
import android.media.MediaMetadataRetriever
import java.io.File

const val PARTIAL = ".part"
const val COMPLETE = ".mp4"

/**
 * The recordings folder and its index. Call from a background thread.
 *
 * @param readDurationMs the length of a video file, or null if it can't be read
 */
class RecordingStore(
    val folder: File,
    private val index: SegmentDao,
    private val reserveBytes: Long = storageReserve(folder.totalSpace),
    private val freeBytes: () -> Long = { folder.usableSpace },
    private val readDurationMs: (File) -> Long? = ::videoDurationMs,
) {
    init {
        folder.mkdirs()
    }

    @Synchronized
    fun add(segment: Segment) = index.put(segment)

    /** Makes the index match the folder, after a crash or a forced stop. */
    @Synchronized
    fun repair() {
        val indexed = index.all().associateBy { it.fileName }
        val files = folder.listFiles().orEmpty()
        files.filter { it.name.endsWith(PARTIAL) }.forEach { it.delete() }

        val complete = files.filter { it.name.endsWith(COMPLETE) }
        for (file in complete.filterNot { it.name in indexed }) {
            val duration = readDurationMs(file)
            val start = startTimeOf(file.name)
            if (duration == null || start == null) {
                file.delete()
            } else {
                index.put(Segment(file.name, start, start + duration, file.length(), 0, 0))
            }
        }
        val present = complete.map { it.name }.toSet()
        indexed.keys.filterNot { it in present }.forEach(index::delete)
    }

    /** Deletes the oldest footage until the reserve is free again. False if that isn't enough. */
    @Synchronized
    fun makeRoom(): Boolean {
        while (freeBytes() < reserveBytes) {
            val oldest = index.oldestUnprotected() ?: return false
            File(folder, oldest.fileName).delete()
            index.delete(oldest.fileName)
        }
        return true
    }

    @Synchronized
    fun hoursThatFit() = hoursThatFit(freeBytes(), index.totalBytes(), reserveBytes)

    @Synchronized
    fun count() = index.all().size

    /** The finished files, oldest first. */
    @Synchronized
    fun segments() = index.all()

    @Synchronized
    fun deleteAll() {
        folder.listFiles().orEmpty().forEach { it.delete() }
        index.all().forEach { index.delete(it.fileName) }
    }

    companion object {
        fun fileName(startedAtMs: Long, suffix: String) = "seg_$startedAtMs$suffix"

        fun startTimeOf(fileName: String) =
            fileName.removePrefix("seg_").substringBefore('.').toLongOrNull()

        /** The app's private folder: other apps can't read the video. */
        fun open(context: Context) = RecordingStore(
            File(context.filesDir, "recordings"),
            RecordingDatabase.get(context).segments(),
        )
    }
}

private fun videoDurationMs(file: File): Long? {
    val reader = MediaMetadataRetriever()
    return try {
        reader.setDataSource(file.path)
        reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
    } catch (e: RuntimeException) {
        null
    } finally {
        reader.release()
    }
}
