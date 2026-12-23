package com.netprotect.app.recording

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow

/** What the recording service is doing, for the screen to show. */
data class RecordingStatus(
    val state: RecordingState = RecordingState.Idle,
    /** On the elapsed-time clock, so changing the phone's time doesn't move it. */
    val startedAtElapsedMs: Long = 0,
    val message: String? = null,
) {
    companion object {
        val current = MutableStateFlow(RecordingStatus())
    }
}

/** Remembers that the user wanted recording to carry on, across crashes and restarts. */
class RecordingWish(context: Context) {
    private val preferences = context.getSharedPreferences("recording", Context.MODE_PRIVATE)

    var wanted: Boolean
        get() = preferences.getBoolean("wanted", false)
        set(value) = preferences.edit().putBoolean("wanted", value).apply()

    /** Set when recording stopped because the phone was too hot, until the user restarts it. */
    var stoppedForHeat: Boolean
        get() = preferences.getBoolean("stoppedForHeat", false)
        set(value) = preferences.edit().putBoolean("stoppedForHeat", value).apply()

    var phoneName: String
        get() = preferences.getString("name", null) ?: "This phone"
        set(value) = preferences.edit().putString("name", value).apply()
}
