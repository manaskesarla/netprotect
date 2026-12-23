package com.netprotect.app.clips

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.netprotect.app.account.AccountState
import com.netprotect.app.account.AccountViewModel
import com.netprotect.app.createBackend
import com.netprotect.app.live.FootageSession
import com.netprotect.app.pairing.Job
import java.text.DateFormat
import java.util.Date

/** Choose a camera, then any time it still has on it. */
@Composable
fun FootageScreen(onLeave: () -> Unit, modifier: Modifier = Modifier, account: AccountViewModel = viewModel()) {
    val home = account.state as? AccountState.Home
    if (home == null) {
        CircularProgressIndicator()
        return
    }
    var cameraId by rememberSaveable { mutableStateOf<String?>(null) }
    val cameras = account.phones.filter { it.role == Job.Camera.wireName }
    val camera = cameras.firstOrNull { it.id == cameraId }
    BackHandler(enabled = camera != null) { cameraId = null }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(camera?.name?.let { "Older footage: $it" } ?: "Older footage", style = MaterialTheme.typography.headlineMedium)
        if (camera == null) {
            Text("The footage stays on the camera phone, so it must be online and recording.")
            if (cameras.isEmpty()) Text("No cameras added yet.")
            cameras.forEach { OutlinedButton({ cameraId = it.id }, Modifier.fillMaxWidth()) { Text(it.name) } }
            Button(onLeave) { Text("Back") }
        } else {
            Footage(home.householdId, camera.id, Modifier.weight(1f))
            TextButton({ cameraId = null }) { Text("Other camera") }
        }
    }
}

@Composable
private fun Footage(householdId: String, deviceId: String, modifier: Modifier) {
    val context = LocalContext.current
    var attempt by remember { mutableIntStateOf(0) }
    val session = remember(deviceId, attempt) {
        FootageSession(context.applicationContext, createBackend(context), householdId, deviceId)
    }
    DisposableEffect(session) {
        session.start()
        onDispose { session.close() }
    }
    val view by session.view.collectAsState()
    /** Where the slider was put, from 0 to 1, or null before it is touched. */
    var moved by remember(deviceId) { mutableStateOf<Float?>(null) }
    var fullScreen by remember { mutableStateOf(false) }
    val time = { ms: Long -> DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(ms)) }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        view.failure?.let {
            Text(it, color = MaterialTheme.colorScheme.error)
            Button({ attempt++ }) { Text("Try again") }
        }
        if (view.connecting) {
            CircularProgressIndicator()
            Text("Connecting…")
        }
        view.video?.let { video ->
            if (!fullScreen) Text("From ${time(view.videoFromMs)}")
            VideoPlayer(video, { fullScreen = it }, Modifier.weight(1f).fillMaxWidth())
        }
        if (fullScreen || view.connecting) return@Column
        if (view.periods.isEmpty()) {
            if (view.failure == null) Text("This camera has no footage yet.")
            return@Column
        }
        val first = view.periods.first().first
        val last = view.periods.last().second
        val span = (last - first).coerceAtLeast(1)
        // Starts a minute before the newest footage.
        val place = moved ?: ((span - MAX_CLIP_MS).coerceAtLeast(0).toFloat() / span)
        val chosen = first + (span * place).toLong()
        val recorded = view.periods.any { chosen >= it.first - 1_000 && chosen <= it.second }

        // Filled where there is footage, empty where the phone wasn't recording or has deleted it.
        val filled = MaterialTheme.colorScheme.primary
        val empty = MaterialTheme.colorScheme.surfaceVariant
        Canvas(Modifier.fillMaxWidth().height(16.dp)) {
            drawRect(empty)
            view.periods.forEach { (from, to) ->
                val left = size.width * (from - first) / span
                drawRect(filled, Offset(left, 0f), Size((size.width * (to - from) / span).coerceAtLeast(2f), size.height))
            }
        }
        Slider(place, { moved = it })
        Text("Recorded from ${time(first)} to ${time(last)}")
        Text(if (recorded) "Chosen: ${time(chosen)}" else "Nothing was recorded at ${time(chosen)}.")
        view.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        view.progress?.let { LinearProgressIndicator({ it }, Modifier.fillMaxWidth()) }
        Button(
            // Choosing the very end would leave nothing to play.
            { session.get(minOf(chosen, last - 5_000).coerceAtLeast(first)) },
            Modifier.fillMaxWidth(),
            enabled = recorded && view.progress == null && view.failure == null,
        ) { Text("Play one minute from here") }
    }
}
