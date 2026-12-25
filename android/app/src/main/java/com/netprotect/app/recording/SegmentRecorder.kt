package com.netprotect.app.recording

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Surface
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * One hardware encoder writing back-to-back files. Frames drawn onto [surface] are encoded
 * once; a new file starts on a keyframe, so every file plays by itself and nothing is lost
 * between them.
 */
class SegmentRecorder(
    private val folder: File,
    private val width: Int,
    private val height: Int,
    private val settings: VideoSettings,
    private val listener: Listener,
) {
    interface Listener {
        /** Frees space. False means there is no room for another file. */
        fun beforeNewFile(): Boolean
        fun onFileComplete(segment: Segment)
        fun onStorageFull()
        fun onError(error: Exception)

        /** The encoded video as it is made, for the black box. Called on the recorder's thread. */
        fun onFormat(format: MediaFormat, width: Int, height: Int, rotation: Int) = Unit
        fun onFrame(data: java.nio.ByteBuffer, keyframe: Boolean, timeUs: Long) = Unit
    }

    /** Degrees the player must turn the picture to show it upright. */
    @Volatile var rotationDegrees = 0

    /** When the last frame was written, on the [SystemClock.elapsedRealtime] clock. */
    @Volatile var lastFrameAt = 0L
        private set

    private val thread = HandlerThread("recorder").apply { start() }
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    private val finished = CountDownLatch(1)
    private var format: MediaFormat? = null
    private var muxer: MediaMuxer? = null
    private var track = 0
    private var file: File? = null
    private var startedAtMs = 0L
    private var firstTimeUs = 0L
    private var lastTimeUs = 0L
    private var failed = false
    private var closed = false
    val surface: Surface

    init {
        val request = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, settings.bitRate)
            setInteger(MediaFormat.KEY_FRAME_RATE, settings.frameRate)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, KEYFRAME_SECONDS)
        }
        codec.setCallback(object : MediaCodec.Callback() {
            override fun onInputBufferAvailable(c: MediaCodec, index: Int) = Unit

            override fun onOutputFormatChanged(c: MediaCodec, changed: MediaFormat) {
                format = changed
                runCatching { listener.onFormat(changed, width, height, rotationDegrees) }
            }

            override fun onOutputBufferAvailable(c: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                try {
                    val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (!config && info.size > 0 && !failed) write(c, index, info)
                    c.releaseOutputBuffer(index, false)
                } catch (e: Exception) {
                    fail(e)
                }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) finished.countDown()
            }

            override fun onError(c: MediaCodec, e: MediaCodec.CodecException) = fail(e)
        }, Handler(thread.looper))
        codec.configure(request, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        surface = codec.createInputSurface()
        codec.start()
    }

    private fun write(c: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
        val keyframe = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
        if (keyframe && (muxer == null || info.presentationTimeUs - firstTimeUs >= SEGMENT_MS * 1000)) {
            finishFile()
            if (!listener.beforeNewFile()) {
                failed = true
                listener.onStorageFull()
                return
            }
            openFile(info.presentationTimeUs)
        }
        val current = muxer ?: return // Nothing is written before the first keyframe.
        lastTimeUs = info.presentationTimeUs
        val shifted = MediaCodec.BufferInfo()
        shifted.set(info.offset, info.size, info.presentationTimeUs - firstTimeUs, info.flags)
        current.writeSampleData(track, c.getOutputBuffer(index)!!, shifted)
        lastFrameAt = SystemClock.elapsedRealtime()
        val data = c.getOutputBuffer(index)!!.duplicate()
        data.position(info.offset)
        data.limit(info.offset + info.size)
        // Never at the recording's expense.
        runCatching { listener.onFrame(data, keyframe, info.presentationTimeUs) }
    }

    private fun openFile(timeUs: Long) {
        startedAtMs = System.currentTimeMillis()
        firstTimeUs = timeUs
        val next = File(folder, RecordingStore.fileName(startedAtMs, PARTIAL))
        muxer = MediaMuxer(next.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).apply {
            setOrientationHint(rotationDegrees)
            track = addTrack(format!!)
            start()
        }
        file = next
    }

    /** Closes the current file and gives it its final name. */
    private fun finishFile() {
        val current = muxer ?: return
        val partial = file!!
        muxer = null
        file = null
        try {
            current.stop()
        } catch (e: IllegalStateException) {
            partial.delete()
            return
        } finally {
            current.release()
        }
        // Stopping just after a new file opens leaves a single frame, which isn't a video.
        if (lastTimeUs == firstTimeUs) {
            partial.delete()
            return
        }
        val complete = File(folder, RecordingStore.fileName(startedAtMs, COMPLETE))
        if (!partial.renameTo(complete)) return
        val endedAtMs = startedAtMs + (lastTimeUs - firstTimeUs) / 1000 + 1000 / settings.frameRate
        listener.onFileComplete(Segment(complete.name, startedAtMs, endedAtMs, complete.length(), width, height))
    }

    private fun fail(error: Exception) {
        if (failed || closed) return
        failed = true
        listener.onError(error)
    }

    /** Finishes the last file. The owner of [surface] releases it once the camera has let go. */
    fun stop() {
        if (closed) return
        closed = true
        runCatching {
            codec.signalEndOfInputStream()
            finished.await(2, TimeUnit.SECONDS)
        }
        val done = CountDownLatch(1)
        Handler(thread.looper).post {
            runCatching { finishFile() }
            done.countDown()
        }
        done.await(2, TimeUnit.SECONDS)
        runCatching { codec.stop() }
        codec.release()
        thread.quitSafely()
    }
}
