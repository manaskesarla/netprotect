package com.netprotect.app.live

import android.content.Context
import com.netprotect.app.Backend
import org.json.JSONObject

/**
 * Where people are in one camera's picture, as it happens. [onSight] gets the boxes and [onStill]
 * one picture if [wantStill] was set. [onFailed] ends it. Main thread only.
 */
class PositionsSession(
    context: Context,
    backend: Backend,
    householdId: String,
    private val deviceId: String,
    private val wantStill: Boolean,
    private val onSight: (JSONObject) -> Unit,
    private val onStill: (JSONObject) -> Unit,
    private val onFailed: (String) -> Unit,
) : DataSession(context, backend, householdId, deviceId, "positions") {
    private var asked = false

    override fun opened() {
        if (wantStill && !asked) asked = send(JSONObject().put("still", true).toString())
    }

    override fun hear(text: String) {
        val message = runCatching { JSONObject(text) }.getOrNull() ?: return
        working()
        if (message.has("boxes")) {
            onSight(
                JSONObject().put("type", "boxes").put("deviceId", deviceId).put("at", message.optLong("at"))
                    .put("width", message.optInt("w")).put("height", message.optInt("h")).put("boxes", message.optJSONArray("boxes")),
            )
        } else if (message.has("still")) {
            onStill(
                JSONObject().put("type", "still").put("deviceId", deviceId).put("image", message.optString("still"))
                    .put("width", message.optInt("w")).put("height", message.optInt("h")),
            )
        }
        opened()
    }

    override fun failed(message: String) = onFailed(message)
}
