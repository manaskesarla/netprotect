package com.netprotect.app.live

import android.graphics.Bitmap
import android.util.Base64
import com.netprotect.app.detect.Sight
import com.netprotect.app.detect.Sightings
import com.netprotect.app.detect.boxesJson
import org.json.JSONObject
import org.webrtc.DataChannel
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

private const val STILL_WIDTH = 480

/**
 * Tells one viewer where people are in this camera's picture: boxes only, no video. The viewer
 * turns them into places in the house, which this phone isn't allowed to know. One still picture
 * is sent when asked, for calibration.
 */
class PositionsServer(private val channel: DataChannel) {
    @Volatile private var wantsStill = false
    private val listener: (Sight) -> Unit = ::send

    init {
        channel.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previous: Long) = Unit
            override fun onStateChange() = Unit
            override fun onMessage(buffer: DataChannel.Buffer) {
                val bytes = ByteArray(buffer.data.remaining()).also { buffer.data.get(it) }
                if (runCatching { JSONObject(String(bytes)).optBoolean("still") }.getOrDefault(false)) wantsStill = true
            }
        })
        Sightings.listeners += listener
    }

    @Synchronized
    private fun send(sight: Sight) {
        if (closed || channel.state() != DataChannel.State.OPEN) return
        val picture = sight.picture
        say(JSONObject().put("boxes", boxesJson(sight.people)).put("at", sight.atMs).put("w", picture.width).put("h", picture.height))
        if (wantsStill) {
            wantsStill = false
            val small = Bitmap.createScaledBitmap(picture, STILL_WIDTH, STILL_WIDTH * picture.height / picture.width, true)
            val jpeg = ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 60, it) }
            say(
                JSONObject().put("still", Base64.encodeToString(jpeg.toByteArray(), Base64.NO_WRAP))
                    .put("w", small.width).put("h", small.height),
            )
        }
    }

    private fun say(message: JSONObject) {
        channel.send(DataChannel.Buffer(ByteBuffer.wrap(message.toString().toByteArray()), false))
    }

    private var closed = false

    /** Before the connection is disposed, which makes the channel unusable. */
    @Synchronized
    fun close() {
        closed = true
        Sightings.listeners -= listener
        channel.unregisterObserver()
    }
}
