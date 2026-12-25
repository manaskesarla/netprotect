package com.netprotect.app.live

import android.content.Context
import com.netprotect.app.Backend
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.io.File
import java.io.OutputStream

private const val SILENT_FOR_MS = 20_000L
private const val LARGEST_BYTES = 30_000_000L

data class FootageView(
    val connecting: Boolean = true,
    val failure: String? = null,
    /** The stretches of time the camera still has. */
    val periods: List<Pair<Long, Long>> = emptyList(),
    /** How much of the asked-for video has arrived, from 0 to 1, or null when none is coming. */
    val progress: Float? = null,
    val message: String? = null,
    val video: File? = null,
    val videoFromMs: Long = 0,
)

/** The viewer's end of older footage from one camera. Main thread only. */
class FootageSession(
    private val context: Context,
    backend: Backend,
    householdId: String,
    deviceId: String,
) : DataSession(context, backend, householdId, deviceId, "recordings") {
    val view = MutableStateFlow(FootageView())

    private var output: OutputStream? = null
    private var partial: File? = null
    private var expected = 0L
    private var received = 0L
    private var count = 0

    /** Asks for the minute starting at [fromMs]. */
    fun get(fromMs: Long) {
        if (view.value.progress != null) return
        if (!send(JSONObject().put("get", fromMs).toString())) return
        view.value = view.value.copy(progress = 0f, message = null, video = null)
        expectMore()
    }

    override fun close() {
        if (closed) return
        super.close()
        view.value.video?.delete()
    }

    override fun failed(message: String) {
        view.value = view.value.copy(connecting = false, progress = null, failure = message)
    }

    override fun abandon() = endTransfer()

    override fun hear(text: String) {
        val message = runCatching { JSONObject(text) }.getOrNull() ?: return
        when {
            message.has("periods") -> {
                working()
                val list = message.getJSONArray("periods")
                val periods = (0 until list.length()).map { list.getJSONArray(it).let { p -> p.getLong(0) to p.getLong(1) } }
                view.value = view.value.copy(connecting = false, periods = periods)
            }
            message.has("missing") -> {
                endTransfer()
                view.value = view.value.copy(progress = null, message = "The camera no longer has that time.")
            }
            message.has("file") -> {
                expected = message.getLong("file")
                if (expected !in 1..LARGEST_BYTES) return fail("The camera sent something unexpected.")
                received = 0
                partial = File(context.cacheDir, "footage-view-${count++}-${System.nanoTime()}.mp4")
                output = partial!!.outputStream()
                view.value = view.value.copy(videoFromMs = message.getLong("from"))
                expectMore()
            }
            message.has("done") -> {
                val file = partial
                output?.close()
                output = null
                partial = null
                main.removeCallbacks(tooSlow)
                view.value = if (file != null && received == expected) {
                    view.value.copy(progress = null, video = file)
                } else {
                    file?.delete()
                    view.value.copy(progress = null, message = "The video didn't arrive complete. Try again.")
                }
            }
        }
    }

    override fun add(bytes: ByteArray) {
        val to = output ?: return
        received += bytes.size
        if (received > expected) return fail("The camera sent something unexpected.")
        to.write(bytes)
        view.value = view.value.copy(progress = received.toFloat() / expected)
        expectMore()
    }

    private fun expectMore() {
        main.removeCallbacks(tooSlow)
        main.postDelayed(tooSlow, SILENT_FOR_MS)
    }

    private fun endTransfer() {
        main.removeCallbacks(tooSlow)
        runCatching { output?.close() }
        output = null
        partial?.delete()
        partial = null
    }
}
