package com.netprotect.app.house

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import com.google.firebase.firestore.DocumentSnapshot
import com.netprotect.app.Backend
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

private const val TAG = "HousePlan"
private const val MAX_CHARACTERS = 200_000
private const val MAX_PLACEMENT_CHARACTERS = 50_000
private const val MAX_FOG_CHARACTERS = 400_000
private const val MAX_WEAKEST_CHARACTERS = 100_000
private const val CLOUD_WAIT_MS = 6_000L

/** What the 3D page may ask the app to do. */
sealed interface PageMessage {
    data object Ready : PageMessage
    data class Save(val plan: String, val ready: Boolean, val placements: String) : PageMessage
    data class Export(val plan: String) : PageMessage
    /** What the fog view has seen, to keep for next time. */
    data class Fog(val memory: String) : PageMessage
    /** The weakest path result, which only the owner may read. */
    data class Weakest(val result: String) : PageMessage
    /** The page is ready for phone health and for changes made on another phone. */
    data object Watch : PageMessage
    /** The 3D view wants, or no longer wants, to know where people are now. */
    data class Positions(val on: Boolean) : PageMessage
    /** One picture from a camera, for calibration. */
    data class Still(val deviceId: String) : PageMessage
    /** A figure was tapped: open that camera's live view. */
    data class Open(val deviceId: String) : PageMessage
}

/** Null for anything that isn't exactly an expected message about this household. */
fun pageMessage(data: String?, householdId: String): PageMessage? {
    if (data == null || data.length > 2 * (MAX_CHARACTERS + MAX_PLACEMENT_CHARACTERS)) return null
    return try {
        val message = JSONObject(data)
        fun plan() = message.getString("plan").takeIf { isPlanFor(it, householdId) }
        when (message.getString("type")) {
            "ready" -> PageMessage.Ready
            "save" -> {
                val placements = message.getString("placements").takeIf(::isPlacements)
                plan()?.let { plan -> placements?.let { PageMessage.Save(plan, message.getBoolean("ready"), it) } }
            }
            "export" -> plan()?.let(PageMessage::Export)
            "watch" -> PageMessage.Watch
            "positions" -> PageMessage.Positions(message.getBoolean("on"))
            "still" -> deviceId(message)?.let(PageMessage::Still)
            "open" -> deviceId(message)?.let(PageMessage::Open)
            "fog" -> message.getString("memory")
                .takeIf { it.length <= MAX_FOG_CHARACTERS && JSONObject(it).has("seen") }?.let(PageMessage::Fog)
            "weakest" -> message.getString("result")
                .takeIf { it.length <= MAX_WEAKEST_CHARACTERS && JSONObject(it).has("routes") }?.let(PageMessage::Weakest)
            else -> null
        }
    } catch (e: JSONException) {
        null
    }
}

private fun deviceId(message: JSONObject) = message.getString("deviceId").takeIf { it.matches(Regex("dev_[a-z0-9_]+")) }

private fun isPlanFor(text: String, householdId: String): Boolean {
    if (text.length > MAX_CHARACTERS) return false
    val plan = JSONObject(text)
    return plan.getInt("version") == 1 && plan.getString("householdId") == householdId &&
        listOf("rooms", "openings", "obstacles").all { plan.optJSONArray(it) != null }
}

/** The camera positions: a list with one entry for each placed phone. */
private fun isPlacements(text: String): Boolean {
    if (text.length > MAX_PLACEMENT_CHARACTERS) return false
    val list = JSONArray(text)
    return (0 until list.length()).all {
        val placement = list.getJSONObject(it)
        placement.getInt("version") == 1 && placement.getString("deviceId").startsWith("dev_")
    }
}

/** [placements] is null in plans saved before cameras could be placed. */
data class SavedPlan(val plan: String, val ready: Boolean, val updatedAt: Long, val placements: String? = null)

/** The copy on this phone, in the app's private storage. */
class HouseStore(context: Context) {
    private val folder = File(context.filesDir, "house")

    private fun file(householdId: String) = AtomicFile(File(folder, "$householdId.json"))

    fun read(householdId: String): SavedPlan? = try {
        val saved = JSONObject(String(file(householdId).readFully()))
        SavedPlan(
            saved.getString("plan"),
            saved.getBoolean("ready"),
            saved.getLong("updatedAt"),
            if (saved.has("placements")) saved.getString("placements") else null,
        )
    } catch (e: IOException) {
        null
    } catch (e: JSONException) {
        null
    }

    fun write(householdId: String, saved: SavedPlan) {
        folder.mkdirs()
        val target = file(householdId)
        val out = target.startWrite()
        try {
            val json = JSONObject().put("plan", saved.plan).put("ready", saved.ready).put("updatedAt", saved.updatedAt).put("placements", saved.placements)
            out.write(json.toString().toByteArray())
            target.finishWrite(out)
        } catch (e: IOException) {
            target.failWrite(out)
            Log.w(TAG, "Could not save the house", e)
        }
    }

    /** What was last seen stays on this phone only. */
    fun readFog(householdId: String) = readText("$householdId.fog.json")

    fun writeFog(householdId: String, memory: String) = writeText("$householdId.fog.json", memory)

    fun readWeakest(householdId: String) = readText("$householdId.weakest.json")

    fun writeWeakest(householdId: String, result: String) = writeText("$householdId.weakest.json", result)

    private fun readText(name: String): String? = try {
        String(AtomicFile(File(folder, name)).readFully())
    } catch (e: IOException) {
        null
    }

    private fun writeText(name: String, text: String) {
        folder.mkdirs()
        val target = AtomicFile(File(folder, name))
        val out = target.startWrite()
        try {
            out.write(text.toByteArray())
            target.finishWrite(out)
        } catch (e: IOException) {
            target.failWrite(out)
            Log.w(TAG, "Could not save $name", e)
        }
    }

    /** Used when the owner signs out. */
    fun clear() {
        folder.deleteRecursively()
    }
}

/**
 * The plan is saved on the phone first, then shared through the household's owner-only record.
 * Whichever copy changed last wins.
 */
class HousePlans(private val store: HouseStore, private val backend: Backend, private val householdId: String) {
    private val document get() = backend.db.document("households/$householdId/private/house")

    /**
     * The newest plan, or null if there is none yet. Throws if this phone has no copy and the
     * cloud can't be reached, so that an empty plan can't overwrite a saved one.
     */
    suspend fun load(): SavedPlan? {
        val local = store.read(householdId)
        val found = try {
            withTimeoutOrNull(CLOUD_WAIT_MS) { document.get().await() }
        } catch (e: Exception) {
            Log.w(TAG, "Could not read the household's plan", e)
            null
        }
        if (found == null) return local ?: throw IOException("The household's plan can't be read")
        val cloud = saved(found)
        return when {
            cloud != null && (local == null || cloud.updatedAt > local.updatedAt) ->
                cloud.also { store.write(householdId, it) }
            local != null && (cloud == null || local.updatedAt > cloud.updatedAt) -> local.also(::send)
            else -> local
        }
    }

    /** Plans saved on another of the owner's phones while this one is showing the house. */
    fun changes(): Flow<SavedPlan> = callbackFlow {
        val listener = document.addSnapshotListener { found, _ ->
            val cloud = found?.let(::saved) ?: return@addSnapshotListener
            if (cloud.updatedAt > (store.read(householdId)?.updatedAt ?: 0)) {
                store.write(householdId, cloud)
                trySend(cloud)
            }
        }
        awaitClose { listener.remove() }
    }

    private val weakest get() = backend.db.document("households/$householdId/private/weakest")

    /** The last weakest path result, from any of the owner's phones, or this one's copy. */
    suspend fun loadWeakest(): String? {
        val cloud = try {
            withTimeoutOrNull(CLOUD_WAIT_MS) { weakest.get().await() }?.getString("result")
        } catch (e: Exception) {
            Log.w(TAG, "Could not read the weakest path", e)
            null
        }
        return cloud ?: store.readWeakest(householdId)
    }

    fun saveWeakest(result: String) {
        store.writeWeakest(householdId, result)
        weakest.set(mapOf("version" to 1, "result" to result, "updatedAt" to System.currentTimeMillis()))
            .addOnFailureListener { Log.w(TAG, "The server refused the weakest path", it) }
    }

    private fun saved(found: DocumentSnapshot) = found.getString("plan")?.let {
        SavedPlan(it, found.getBoolean("ready") == true, found.getLong("updatedAt") ?: 0, found.getString("placements"))
    }

    fun save(plan: String, ready: Boolean, placements: String) {
        val saved = SavedPlan(plan, ready, System.currentTimeMillis(), placements)
        store.write(householdId, saved)
        send(saved)
    }

    /** Not awaited: Firestore keeps the write until there is a connection. */
    private fun send(saved: SavedPlan) {
        val fields = mutableMapOf<String, Any>(
            "version" to 1, "plan" to saved.plan, "ready" to saved.ready, "updatedAt" to saved.updatedAt,
        )
        saved.placements?.let { fields["placements"] = it }
        document.set(fields)
            .addOnFailureListener { Log.w(TAG, "The server refused the plan", it) }
    }
}
