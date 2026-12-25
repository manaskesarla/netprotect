package com.netprotect.app.sensor

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.max

private val MOUNTING = listOf(
    "Fix the phone to the door or window itself if it is light and can't be crushed. " +
        "On the frame it hears knocks well but may miss gentle opening.",
    "Use a removable mount that can hold its weight.",
    "Keep it away from hinges, water, sunlight and escape routes.",
    "Make sure the charging cable can't be pulled or trip anyone.",
)

fun describe(kind: Kind) = when (kind) {
    Kind.Knock -> "Knock"
    Kind.Opened -> "Opened or moved"
    Kind.ForcedEntry -> "Strong impact"
}

private const val SLOWEST_USEFUL = 40

private data class Step(val kind: Kind, val times: Int, val ask: String)

private val STEPS = listOf(
    Step(Kind.Knock, 3, "Knock three times, waiting 4 seconds between knocks."),
    Step(Kind.Opened, 3, "Open and close the door or window three times, waiting 4 seconds after each."),
    Step(Kind.ForcedEntry, 1, "Give one firm push that won't damage anything. Never hit glass."),
)

/** A paired sensor phone: mounting, the live graph and guided setup. */
@Composable
fun SensorScreen() {
    val context = LocalContext.current
    val state by SensorStatus.current.collectAsState()
    val wish = remember { SensorWish(context) }
    // Starting again after the app was closed.
    LaunchedEffect(Unit) { if (wish.wanted && state.phase == Phase.Off) SensorService.start(context) }
    // The notification is how the phone shows it is listening; listening works without it.
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        SensorService.start(context)
    }

    state.message?.let { Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center) }
    if (state.phase == Phase.Off) {
        Text("Mounting", style = MaterialTheme.typography.titleLarge)
        MOUNTING.forEach { Text(it) }
        Text("When you start, leave the door or window still for one minute.", textAlign = TextAlign.Center)
        Button(
            { if (Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else SensorService.start(context) },
            Modifier.fillMaxWidth(),
        ) { Text("Start listening") }
        return
    }

    Graph(state.window, state.threshold)
    Text(
        "${state.readingsPerSecond} readings a second" +
            if (state.hasGyroscope) "" else ". No gyroscope, so gentle opening may be missed.",
        style = MaterialTheme.typography.bodySmall,
        textAlign = TextAlign.Center,
    )
    if (state.readingsPerSecond in 1..<SLOWEST_USEFUL) {
        Text(
            "This phone reads its sensor too slowly to be a good sensor. Knocks may be missed.",
            color = MaterialTheme.colorScheme.error,
            textAlign = TextAlign.Center,
        )
    }
    if (state.moved) {
        Text(
            "The phone seems to have slipped. Check the mount, then calibrate again.",
            color = MaterialTheme.colorScheme.error,
            textAlign = TextAlign.Center,
        )
    }
    if (state.phase == Phase.Calibrating) {
        Text("Calibrating. Leave the door or window still.", style = MaterialTheme.typography.titleMedium)
        LinearProgressIndicator({ state.calibrated }, Modifier.fillMaxWidth())
        if (state.restarts > 0) Text("Something moved, so the minute started again.")
    } else {
        Text("Listening", style = MaterialTheme.typography.titleLarge)
        state.latest?.let { Text("Last: ${describe(it.kind)}") }
        Setup(state, wish)
    }
    OutlinedButton({ SensorService.calibrate(context) }, Modifier.fillMaxWidth()) { Text("Calibrate again") }
    TextButton({ SensorService.stop(context) }) { Text("Stop listening") }
}

@Composable
private fun Setup(state: SensorState, wish: SensorWish) {
    var step by remember { mutableStateOf<Int?>(null) }
    var trials by remember { mutableStateOf(emptyList<Trial>()) }
    var found by remember { mutableStateOf(emptyList<Detected>()) }
    var seen by remember { mutableStateOf(state.count) }

    // Leaving the screen part way through must not leave alerts switched off.
    DisposableEffect(Unit) { onDispose { SensorStatus.practising = false } }
    SensorStatus.practising = step != null
    LaunchedEffect(state.count) {
        if (step != null && state.count > seen) state.latest?.let { found = found + it }
        seen = state.count
    }

    val current = step
    if (current == null) {
        Button({ step = 0; trials = emptyList(); found = emptyList() }, Modifier.fillMaxWidth()) {
            Text("Guided setup")
        }
        return
    }
    if (current < STEPS.size) {
        val asked = STEPS[current]
        Text("Step ${current + 1} of ${STEPS.size}. No one is alerted during setup.")
        Text(asked.ask, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        val trial = Trial(asked.kind, found, asked.times)
        Text("Recognised ${trial.recognised} of ${asked.times}")
        found.lastOrNull()?.let { Text("Heard: ${describe(it.kind)}") }
        Button({ trials = trials + trial; found = emptyList(); step = current + 1 }, Modifier.fillMaxWidth()) { Text("Next") }
    } else {
        trials.forEachIndexed { i, trial -> Text("${describe(STEPS[i].kind)}: ${trial.recognised} of ${trial.asked}") }
        val suggested = suggest(trials, state.sensitivity)
        Text("Suggested sensitivity: ${suggested.name}. Test again to check it.", textAlign = TextAlign.Center)
        Text("A sensitivity the owner chooses on their phone wins over this one.", style = MaterialTheme.typography.bodySmall)
        Button({ wish.sensitivity = suggested; step = null }, Modifier.fillMaxWidth()) { Text("Use ${suggested.name}") }
    }
    TextButton({ step = null }) { Text("Leave setup") }
}

/** The last 2 seconds of movement. The line across is what it must rise above to count. */
@Composable
private fun Graph(window: List<Float>, threshold: Float) {
    val colour = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxWidth().height(96.dp)) {
        val top = max(threshold * 3, window.maxOrNull() ?: 0f).coerceAtLeast(1f)
        fun y(value: Float) = size.height * (1 - value / top)
        for (i in 1 until window.size) {
            val step = size.width / (window.size - 1)
            drawLine(colour, Offset((i - 1) * step, y(window[i - 1])), Offset(i * step, y(window[i])), 3f)
        }
        if (threshold > 0) drawLine(Color.Gray, Offset(0f, y(threshold)), Offset(size.width, y(threshold)), 2f)
    }
}
