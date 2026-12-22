package com.netprotect.cameratest

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

/** Hardware H.264 encoder fed through [surface], written to an MP4 file. */
class Recorder(file: File, width: Int, height: Int, private val fps: Int = 30) {
    val frames = AtomicInteger()
    val dropped = AtomicInteger()

    private val thread = HandlerThread("recorder").apply { start() }
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    private val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private val finished = CountDownLatch(1)
    private var track = -1
    private var lastTimeUs = 0L
    val surface: Surface

    init {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, width * height * 2)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        }
        codec.setCallback(object : MediaCodec.Callback() {
            override fun onInputBufferAvailable(c: MediaCodec, index: Int) = Unit

            override fun onOutputBufferAvailable(c: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                if (!config && info.size > 0 && track >= 0) {
                    muxer.writeSampleData(track, c.getOutputBuffer(index)!!, info)
                    count(info.presentationTimeUs)
                }
                c.releaseOutputBuffer(index, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) finished.countDown()
            }

            override fun onOutputFormatChanged(c: MediaCodec, format: MediaFormat) {
                track = muxer.addTrack(format)
                muxer.start()
            }

            override fun onError(c: MediaCodec, e: MediaCodec.CodecException) = throw e
        }, Handler(thread.looper))
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        surface = codec.createInputSurface()
        codec.start()
    }

    /** A gap longer than one frame interval means frames were lost on the way. */
    private fun count(timeUs: Long) {
        if (lastTimeUs > 0) {
            val missed = ((timeUs - lastTimeUs) * fps / 1_000_000.0).roundToInt() - 1
            if (missed > 0) dropped.addAndGet(missed)
        }
        lastTimeUs = timeUs
        frames.incrementAndGet()
    }

    fun stop() {
        codec.signalEndOfInputStream()
        finished.await(3, TimeUnit.SECONDS)
        codec.stop()
        codec.release()
        if (track >= 0) muxer.stop()
        muxer.release()
        surface.release()
        thread.quitSafely()
    }
}
