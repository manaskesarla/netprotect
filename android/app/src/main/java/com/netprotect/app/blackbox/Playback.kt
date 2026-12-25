package com.netprotect.app.blackbox

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/**
 * Opens a saved copy with the session's key and writes it as a video. Throws if anything in it
 * was changed. Used on the owner's phone only.
 */
fun toVideo(saved: ByteArray, key: (sessionId: String) -> ByteArray, out: File) {
    val (sessionId, sealed) = unpack(saved)
    val session = Session(sessionId, key(sessionId))
    val pieces = sealed.map(session::open)
    val first = pieces.firstOrNull() ?: error("The saved video is empty")
    val setup = first.setup
    val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, setup.width, setup.height).apply {
        setByteBuffer("csd-0", ByteBuffer.wrap(setup.csd0))
        setByteBuffer("csd-1", ByteBuffer.wrap(setup.csd1))
    }
    val muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    try {
        muxer.setOrientationHint(setup.rotation)
        val track = muxer.addTrack(format)
        muxer.start()
        val start = first.frames.first().timeUs
        var last = -1L
        val info = MediaCodec.BufferInfo()
        // A change of picture size part way through would need a second file, so it ends there.
        for (piece in pieces.takeWhile { it.setup.width == setup.width && it.setup.height == setup.height }) {
            for (frame in piece.frames) {
                val time = frame.timeUs - start
                if (time <= last) continue
                last = time
                info.set(0, frame.data.size, time, if (frame.keyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                muxer.writeSampleData(track, ByteBuffer.wrap(frame.data), info)
            }
        }
        muxer.stop()
    } finally {
        muxer.release()
    }
}
