package com.netprotect.app.clips

import org.json.JSONObject
import org.json.JSONArray
import com.netprotect.app.house.Replay
import com.netprotect.app.house.HouseScreen
import androidx.compose.runtime.mutableLongStateOf
import android.app.DatePickerDialog
import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.firebase.Timestamp
import com.google.firebase.firestore.AggregateField
import com.google.firebase.firestore.AggregateSource
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.Query
import com.netprotect.app.account.AccountState
import com.netprotect.app.blackbox.toVideo
import com.netprotect.app.health.reasonText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.netprotect.app.account.AccountViewModel
import com.netprotect.app.createBackend
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.io.File
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.Calendar
import java.util.Date

private const val TAG = "Timeline"
private const val PAGE = 20

private data class Entry(
    val id: String,
    val deviceId: String,
    val type: String,
    val startedAtMs: Long,
    val reason: String? = null,
)

private data class CloudClip(
    val id: String,
    val eventId: String,
    val startedAtMs: Long,
    val seconds: Double,
    val status: String?,
    val note: String?,
    /** A sealed black box copy, opened here with the key only the owner can fetch. */
    val sealed: Boolean = false,
)

private val TYPES = listOf(
    null to "All", "person" to "Person", "offline" to "Offline", "overheat" to "Too hot", "low_battery" to "Low battery",
    "tamper" to "Moved or gone",
)

private fun downloads(context: Context) = File(context.cacheDir, "clips").apply { mkdirs() }

/** Videos the owner watched are removed from this phone when they sign out. */
fun clearDownloads(context: Context) {
    downloads(context).deleteRecursively()
}

/** Events newest first, with their cloud clips. They play with the camera phone switched off. */
@Composable
fun TimelineScreen(onLeave: () -> Unit, modifier: Modifier = Modifier, account: AccountViewModel = viewModel()) {
    val home = account.state as? AccountState.Home
    if (home == null) {
        CircularProgressIndicator()
        return
    }
    val context = LocalContext.current
    val backend = remember { createBackend(context) }
    val household = remember(home.householdId) { backend.db.document("households/${home.householdId}") }
    val scope = rememberCoroutineScope()

    var camera by rememberSaveable { mutableStateOf<String?>(null) }
    var type by rememberSaveable { mutableStateOf<String?>(null) }
    /** The start of the chosen day, or null for every day. */
    var day by rememberSaveable { mutableStateOf<Long?>(null) }
    var limit by rememberSaveable { mutableIntStateOf(PAGE) }
    var entries by remember { mutableStateOf<List<Entry>?>(null) }
    val clips = remember { mutableStateMapOf<String, List<CloudClip>>() }
    var problem by remember { mutableStateOf<String?>(null) }
    var playing by remember { mutableStateOf<File?>(null) }
    var fullScreen by remember { mutableStateOf(false) }
    var fetching by remember { mutableStateOf(false) }
    /** The saved positions shown beside the video, for a 3D replay. */
    var track by remember { mutableStateOf<String?>(null) }
    var clipFrom by remember { mutableLongStateOf(0) }
    var position by remember { mutableLongStateOf(0) }
    var deleting by remember { mutableStateOf<CloudClip?>(null) }
    var usage by remember { mutableStateOf<String?>(null) }
    var limitReached by remember { mutableStateOf(false) }

    DisposableEffect(camera, type, day, limit) {
        var query: Query = household.collection("events")
        camera?.let { query = query.whereEqualTo("deviceId", it) }
        type?.let { query = query.whereEqualTo("type", it) }
        day?.let {
            query = query.whereGreaterThanOrEqualTo("startedAt", Timestamp(Date(it)))
                .whereLessThan("startedAt", Timestamp(Date(it + 24 * 3600_000L)))
        }
        val listener = query.orderBy("startedAt", Query.Direction.DESCENDING).limit(limit.toLong())
            .addSnapshotListener { snapshot, failure ->
                if (failure != null) {
                    Log.w(TAG, "Could not load events", failure)
                    problem = "Could not load the timeline."
                }
                entries = snapshot?.documents?.map {
                    Entry(
                        it.id,
                        it.getString("deviceId").orEmpty(),
                        it.getString("type").orEmpty(),
                        it.getTimestamp("startedAt")?.toDate()?.time ?: 0,
                        reasonText(it.getString("reason")),
                    )
                } ?: entries
            }
        onDispose { listener.remove() }
    }

    // Firestore looks up at most 30 events at a time.
    val wanted = entries.orEmpty().filter { it.type == "person" || it.type == "tamper" }.map { it.id }
    DisposableEffect(wanted) {
        val listeners = wanted.chunked(30).map { ids ->
            household.collection("clips").whereIn("eventId", ids).addSnapshotListener { snapshot, _ ->
                val found = snapshot?.documents?.map(::cloudClip) ?: return@addSnapshotListener
                val grouped = found.sortedBy { it.startedAtMs }.groupBy { it.eventId }
                ids.forEach { clips[it] = grouped[it].orEmpty() }
            }
        }
        onDispose { listeners.forEach { it.remove() } }
    }

    DisposableEffect(Unit) {
        val listener = household.collection("usage").document(utcDay(System.currentTimeMillis()))
            .addSnapshotListener { snapshot, _ -> limitReached = snapshot?.getBoolean("limitReached") == true }
        onDispose { listener.remove() }
    }
    LaunchedEffect(clips.values.toList()) {
        runCatching {
            val total = AggregateField.sum("sizeBytes")
            val result = household.collection("clips").whereEqualTo("uploadStatus", "uploaded")
                .aggregate(AggregateField.count(), total).get(AggregateSource.SERVER).await()
            val stored = if (result.count == 1L) "1 clip" else "${result.count} clips"
            usage = "$stored stored, ${"%.1f".format((result.getLong(total) ?: 0) / 1e6)} MB"
        }
    }

    fun play(clip: CloudClip, in3d: Boolean = false) {
        fetching = true
        problem = null
        track = null
        clipFrom = clip.startedAtMs
        position = 0
        scope.launch {
            if (in3d) {
                track = runCatching { replayMessage(household.collection("tracks").document(clip.eventId).get().await()) }
                    .getOrNull()
                if (track == null) {
                    problem = "There is no 3D replay for this event."
                    fetching = false
                    return@launch
                }
            }
            val file = File(downloads(context), (if (clip.sealed) OPENED else "") + "${clip.id}.mp4")
            try {
                if (clip.sealed) {
                    openSealed(context, household, home.householdId, clip.id, file)
                    playing = file
                    fetching = false
                    return@launch
                }
                if (!file.exists()) {
                    // Fetched with the signed-in account's permission, so there is no link to leak.
                    val partial = File(downloads(context), "${clip.id}.part")
                    backend.storage.reference.child("households/${home.householdId}/clips/${clip.id}.mp4")
                        .getFile(partial).await()
                    check(partial.renameTo(file))
                }
                playing = file
            } catch (e: Exception) {
                Log.w(TAG, "Could not fetch a clip", e)
                problem = "Could not fetch the video. Check your connection."
            }
            fetching = false
        }
    }

    /** An opened black box video is deleted as soon as it has been watched. */
    fun close() {
        playing?.takeIf { it.name.startsWith(OPENED) }?.delete()
        playing = null
        fullScreen = false
    }
    DisposableEffect(Unit) {
        onDispose { downloads(context).listFiles()?.filter { it.name.startsWith(OPENED) }?.forEach { it.delete() } }
    }

    BackHandler(enabled = playing != null, onBack = ::close)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        playing?.let { file ->
            val replay = track
            VideoPlayer(
                file, { fullScreen = it }, Modifier.weight(1f).fillMaxWidth(),
                onPosition = if (replay == null) null else { at -> position = at },
            )
            if (replay != null && !fullScreen) {
                HouseScreen(Modifier.weight(1f).fillMaxWidth(), replay = remember(replay) { Replay(replay) { clipFrom + position } })
            }
            if (!fullScreen) Button(::close, Modifier.fillMaxWidth()) { Text("Close video") }
            return@Column
        }
        Text("Timeline", style = MaterialTheme.typography.headlineMedium)
        usage?.let { Text(it) }
        if (limitReached) Text("Today's upload limit is reached. New clips stay on the camera phones.")
        problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        Chips(listOf<Pair<String?, String>>(null to "All cameras") + account.phones.map { it.id to it.name }, camera) {
            camera = it
            limit = PAGE
        }
        Chips(TYPES, type) { type = it; limit = PAGE }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ pickDay(context) { day = it; limit = PAGE } }) {
                Text(day?.let { DateFormat.getDateInstance().format(Date(it)) } ?: "Choose a day")
            }
            if (day != null) TextButton({ day = null }) { Text("Every day") }
        }
        if (fetching) CircularProgressIndicator()

        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val list = entries
            if (list == null) item { CircularProgressIndicator() }
            else if (list.isEmpty()) item { Text("Nothing to show.") }
            items(list.orEmpty(), key = { it.id }) { entry ->
                val name = account.phones.firstOrNull { it.id == entry.deviceId }?.name ?: "Removed phone"
                val what = TYPES.firstOrNull { it.first == entry.type }?.second ?: entry.type
                val found = clips[entry.id].orEmpty()
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text("$what · $name", style = MaterialTheme.typography.titleMedium)
                        Text(DateFormat.getDateTimeInstance().format(Date(entry.startedAtMs)))
                        if (entry.type == "person" && found.isEmpty()) Text("No video yet")
                        entry.reason?.let { Text(it) }
                        found.forEach { clip ->
                            val state = videoState(clip.status, clip.note)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (state == null && !clip.sealed) Thumbnail(home.householdId, clip.id)
                                Column(Modifier.padding(start = 8.dp)) {
                                    // The phone holding a sealed copy sends it, not the camera.
                                    val words = state?.takeUnless { clip.sealed } ?: state?.let { "Waiting to upload" }
                                    Text("${clip.seconds.toInt()} s" + (words?.let { " · $it" } ?: ""))
                                    Row {
                                        if (state == null) TextButton({ play(clip) }, enabled = !fetching) { Text("Play") }
                                        if (state == null && entry.type == "person") {
                                            TextButton({ play(clip, in3d = true) }, enabled = !fetching) { Text("3D replay") }
                                        }
                                        TextButton({ deleting = clip }) { Text("Delete") }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if ((list?.size ?: 0) >= limit) {
                item { TextButton({ limit += PAGE }) { Text("Load more") } }
            }
        }
        Button(onLeave) { Text("Back") }
    }

    deleting?.let { clip ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete this clip?") },
            text = { Text("It is removed from the cloud for everyone. This can't be undone.") },
            confirmButton = {
                TextButton({
                    deleting = null
                    scope.launch {
                        try {
                            backend.functions.getHttpsCallable("deleteClip").call(mapOf("clipId" to clip.id)).await()
                            File(downloads(context), "${clip.id}.mp4").delete()
                        } catch (e: Exception) {
                            Log.w(TAG, "Could not delete a clip", e)
                            problem = "Could not delete the clip. Check your connection."
                        }
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton({ deleting = null }) { Text("Keep") } },
        )
    }
}

private fun cloudClip(record: DocumentSnapshot) = CloudClip(
    record.id,
    record.getString("eventId").orEmpty(),
    record.getTimestamp("startedAt")?.toDate()?.time ?: 0,
    record.getDouble("durationSeconds") ?: 0.0,
    record.getString("uploadStatus"),
    record.getString("note"),
    sealed = record.getString("source") == "black_box",
)

private const val OPENED = "opened_"

/** A saved track as the message the 3D page takes, with real times. Null if there is none. */
private fun replayMessage(record: DocumentSnapshot): String? {
    val startedAt = record.getTimestamp("startedAt")?.toDate()?.time ?: return null
    val samples = JSONArray(record.getString("samples") ?: return null)
    for (i in 0 until samples.length()) samples.getJSONArray(i).let { it.put(0, startedAt + it.getLong(0)) }
    return JSONObject().put("type", "replay").put("deviceId", record.getString("deviceId"))
        .put("width", record.getLong("width")).put("height", record.getLong("height")).put("samples", samples).toString()
}

/** Downloads a sealed copy, fetches its key and writes a video this phone can play. */
private suspend fun openSealed(
    context: Context,
    household: com.google.firebase.firestore.DocumentReference,
    householdId: String,
    clipId: String,
    out: File,
) {
    val sealed = File(downloads(context), "$clipId.bin")
    createBackend(context).storage.reference.child("households/$householdId/clips/$clipId.bin").getFile(sealed).await()
    val sessionId = clipId.removePrefix("clip_").substringBeforeLast('_')
    val key = household.collection("keys").document(sessionId).get().await().getString("key")!!
    withContext(Dispatchers.IO) {
        toVideo(sealed.readBytes(), { key.chunked(2).map { it.toInt(16).toByte() }.toByteArray() }, out)
        sealed.delete()
    }
}

@Composable
private fun <T> Chips(choices: List<Pair<T, String>>, chosen: T, choose: (T) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        choices.forEach { (value, label) ->
            FilterChip(selected = value == chosen, onClick = { choose(value) }, label = { Text(label) })
        }
    }
}

@Composable
private fun Thumbnail(householdId: String, clipId: String) {
    val context = LocalContext.current
    var picture by remember(clipId) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(clipId) {
        runCatching {
            val bytes = createBackend(context).storage.reference
                .child("households/$householdId/clips/$clipId.jpg").getBytes(200_000).await()
            picture = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }
    }
    picture?.let { Image(it, "Picture from the clip", Modifier.width(96.dp).aspectRatio(it.width.toFloat() / it.height)) }
}

private fun pickDay(context: Context, chosen: (Long) -> Unit) {
    val today = Calendar.getInstance()
    DatePickerDialog(
        context,
        { _, year, month, date ->
            chosen(Calendar.getInstance().apply { clear(); set(year, month, date) }.timeInMillis)
        },
        today.get(Calendar.YEAR),
        today.get(Calendar.MONTH),
        today.get(Calendar.DAY_OF_MONTH),
    ).show()
}

/** The day the server counts uploads against. */
private fun utcDay(ms: Long) = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))
