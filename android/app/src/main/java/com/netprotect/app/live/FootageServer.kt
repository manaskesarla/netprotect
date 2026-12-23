package com.netprotect.app.live

import android.content.Context
import android.util.Log
import com.netprotect.app.clips.MAX_CLIP_MS
import com.netprotect.app.clips.Source
import com.netprotect.app.clips.join
import com.netprotect.app.clips.periods
import com.netprotect.app.recording.RecordingStore
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.DataChannel
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.Executors

private const val TAG = "FootageServer"
private const val CHUNK_BYTES = 16 * 1024
private const val BUFFER_BYTES = 1_000_000L

/**
 * The camera's end of older footage. It says which times are recorded, and sends the minute the
 * viewer asks for, over the session's encrypted connection. Nothing is stored in the cloud.
 */
class FootageServer(private val context: Context, private val channel: DataChannel) : DataChannel.Observer {
    private val worker = Executors.newSingleThreadExecutor()
    private val lock = Any()
    private var closed = false
    private var greeted = false

    init {
        channel.registerObserver(this)
    }

    override fun onStateChange() {
        worker.execute {
            val open = synchronized(lock) { !closed && channel.state() == DataChannel.State.OPEN }
            if (open && !greeted) {
                greeted = true
                sendPeriods()
            }
        }
    }

    override fun onBufferedAmountChange(previous: Long) = Unit

    override fun onMessage(buffer: DataChannel.Buffer) {
        val bytes = ByteArray(buffer.data.remaining()).also { buffer.data.get(it) }
        val from = runCatching { JSONObject(String(bytes)).getLong("get") }.getOrNull() ?: return
        runCatching { worker.execute { sendSection(from) } }
    }

    private fun sendPeriods() {
        val found = periods(RecordingStore.open(context).segments().map { it.startedAtMs to it.endedAtMs })
        say(JSONObject().put("periods", JSONArray(found.map { JSONArray(listOf(it.first, it.second)) })))
    }

    private fun sendSection(fromMs: Long) {
        val file = File.createTempFile("footage", ".mp4", context.cacheDir)
        try {
            val store = RecordingStore.open(context)
            val toMs = fromMs + MAX_CLIP_MS
            val sources = store.segments().filter { it.endedAtMs > fromMs && it.startedAtMs < toMs }
                .map { Source(File(store.folder, it.fileName), it.startedAtMs) }
            val joined = if (sources.isEmpty()) null else join(sources, fromMs, toMs, file)
            if (joined == null) {
                say(JSONObject().put("missing", true))
                return
            }
            say(JSONObject().put("file", file.length()).put("from", joined.startMs))
            file.inputStream().use { input ->
                val chunk = ByteArray(CHUNK_BYTES)
                while (true) {
                    val size = input.read(chunk)
                    if (size < 0) break
                    // Waits for the connection rather than filling memory.
                    while (waiting()) Thread.sleep(20)
                    if (!send(ByteBuffer.wrap(chunk.copyOf(size)), binary = true)) return
                }
            }
            say(JSONObject().put("done", true))
        } catch (e: Exception) {
            // The old file may have been deleted to make room while it was being read.
            Log.w(TAG, "Could not send footage", e)
            say(JSONObject().put("missing", true))
        } finally {
            file.delete()
        }
    }

    private fun waiting() = synchronized(lock) { !closed && channel.bufferedAmount() > BUFFER_BYTES }

    private fun say(message: JSONObject) = send(ByteBuffer.wrap(message.toString().toByteArray()), binary = false)

    private fun send(data: ByteBuffer, binary: Boolean) =
        synchronized(lock) { !closed && channel.send(DataChannel.Buffer(data, binary)) }

    /** Nothing touches the channel after this returns. */
    fun close() {
        synchronized(lock) { closed = true }
        channel.unregisterObserver()
        worker.shutdown()
    }
}
