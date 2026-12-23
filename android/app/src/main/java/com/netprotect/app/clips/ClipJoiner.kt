package com.netprotect.app.clips

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/** One recording file and the clock time of its first frame. */
data class Source(val file: File, val startedAtMs: Long)

/** The clock times a joined file really covers. */
data class Joined(val startMs: Long, val endMs: Long)

/**
 * Copies the frames between two times from back-to-back recording files into one video, without
 * encoding again. It starts at the last keyframe at or before [fromMs]. Returns null when there
 * is nothing to copy. It stops early at a file whose video format differs, such as after the
 * phone lowered its quality: the caller continues from [Joined.endMs].
 */
fun join(sources: List<Source>, fromMs: Long, toMs: Long, out: File): Joined? {
    var muxer: MediaMuxer? = null
    var format: MediaFormat? = null
    var track = 0
    var firstUs = -1L
    var lastUs = -1L
    var frameUs = 66_000L
    val buffer = ByteBuffer.allocate(1 shl 21)
    val info = MediaCodec.BufferInfo()
    var finished = false
    try {
        for (source in sources.sortedBy { it.startedAtMs }) {
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(source.file.path)
                val index = (0 until extractor.trackCount).firstOrNull {
                    extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
                } ?: continue
                val found = extractor.getTrackFormat(index)
                val current = format
                if (current != null && !sameVideo(current, found)) break
                extractor.selectTrack(index)
                val baseUs = source.startedAtMs * 1000
                if (muxer == null) {
                    extractor.seekTo((fromMs * 1000 - baseUs).coerceAtLeast(0), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                }
                while (!finished) {
                    buffer.clear()
                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0) break
                    val atUs = baseUs + extractor.sampleTime
                    if (atUs > toMs * 1000) {
                        finished = true
                        break
                    }
                    val key = extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                    if (muxer == null) {
                        // A file that ends before the wanted time has nothing to give.
                        if (!key) {
                            extractor.advance()
                            continue
                        }
                        format = found
                        muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).apply {
                            setOrientationHint(rotationOf(source.file))
                            track = addTrack(found)
                            start()
                        }
                        firstUs = atUs
                    }
                    // Times only ever move forward, even across the join between two files.
                    val outUs = maxOf(atUs - firstUs, if (lastUs < 0) 0 else lastUs + 1_000)
                    if (lastUs >= 0) frameUs = (outUs - lastUs).coerceIn(10_000, 200_000)
                    lastUs = outUs
                    info.set(0, size, outUs, if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                    muxer.writeSampleData(track, buffer, info)
                    extractor.advance()
                }
            } finally {
                extractor.release()
            }
            if (finished) break
        }
        val written = muxer ?: return null
        // A single frame isn't a video, and neither is footage that ends before the wanted time.
        if (lastUs <= 0 || firstUs + lastUs < fromMs * 1000) return null
        written.stop()
        return Joined(firstUs / 1000, (firstUs + lastUs + frameUs) / 1000)
    } finally {
        runCatching { muxer?.release() }
    }
}

private fun sameVideo(a: MediaFormat, b: MediaFormat) =
    listOf(MediaFormat.KEY_WIDTH, MediaFormat.KEY_HEIGHT).all { a.getInteger(it) == b.getInteger(it) } &&
        listOf("csd-0", "csd-1").all { a.getByteBuffer(it) == b.getByteBuffer(it) }

private fun <T> read(file: File, work: (MediaMetadataRetriever) -> T): T? {
    val reader = MediaMetadataRetriever()
    return try {
        reader.setDataSource(file.path)
        work(reader)
    } catch (e: RuntimeException) {
        null
    } finally {
        reader.release()
    }
}

private fun rotationOf(file: File) =
    read(file) { it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() } ?: 0

fun durationMsOf(file: File): Long? =
    read(file) { it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() }

/** A small picture from the middle of a video. False if the video can't be opened. */
fun thumbnail(video: File, out: File): Boolean {
    val middleUs = (durationMsOf(video) ?: return false) * 500
    val frame = read(video) { it.getFrameAtTime(middleUs) ?: it.getFrameAtTime(0) } ?: return false
    val small = Bitmap.createScaledBitmap(frame, 320, (320 * frame.height / frame.width).coerceAtLeast(1), true)
    out.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 70, it) }
    return true
}
