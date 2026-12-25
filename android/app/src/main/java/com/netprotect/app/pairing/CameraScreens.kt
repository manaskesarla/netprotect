package com.netprotect.app.pairing

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.awaitCancellation
import com.netprotect.app.health.PhoneCondition
import com.netprotect.app.health.PhoneHealth
import com.netprotect.app.health.SafetyCheck
import com.netprotect.app.health.SafetyCheckScreen
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import com.netprotect.app.recording.RecordingWish
import com.netprotect.app.sensor.SensorScreen
import com.netprotect.app.sensor.SensorService
import com.netprotect.app.sensor.SensorWish
import com.netprotect.app.recording.RecordingStore
import com.netprotect.app.recording.RecordingStatus
import com.netprotect.app.recording.RecordingState
import com.netprotect.app.recording.RecordingService
import com.netprotect.app.recording.RecordingPanel
import androidx.compose.runtime.rememberCoroutineScope

/** Camera mode: pair this phone, then show that it is connected. */
@Composable
fun CameraScreens(onLeave: () -> Unit, camera: CameraViewModel = viewModel()) {
    val context = LocalContext.current
    val safety = remember { SafetyCheck(context) }
    var checked by remember { mutableStateOf(safety.done || RecordingStatus.current.value.state != RecordingState.Idle) }
    if (!checked) {
        SafetyCheckScreen(onChecked = { safety.done = true; checked = true }, onLeave)
        return
    }
    LaunchedEffect(Unit) { camera.refresh() }
    // Watches the temperature, and reports to the owner, while this screen is visible.
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            PhoneHealth.hold(context)
            try {
                awaitCancellation()
            } finally {
                PhoneHealth.release()
            }
        }
    }
    // Recording works without pairing, for a phone on its own.
    var alone by rememberSaveable {
        mutableStateOf(RecordingStatus.current.value.state != RecordingState.Idle || RecordingWish(context).wanted)
    }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        camera.error?.let { Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center) }
        when (val state = camera.state) {
            CameraState.Loading -> CircularProgressIndicator()
            CameraState.OwnerSignedIn -> {
                Text(
                    "You're signed in as the owner on this phone. Sign out in viewer settings before using it as a camera.",
                    textAlign = TextAlign.Center,
                )
                Button(onLeave) { Text("Back") }
            }
            CameraState.NotPaired -> if (alone) {
                Text("This phone only", style = MaterialTheme.typography.headlineMedium)
                RecordingPanel("This phone")
                TextButton({ alone = false }) { Text("Pair this phone instead") }
                TextButton(onLeave) { Text("Back") }
            } else {
                EnterCode(camera, onLeave)
                TextButton({ alone = true }) { Text("Record on this phone only") }
            }
            is CameraState.Naming -> NamePhone(camera)
            is CameraState.Paired -> Paired(state, onLeave)
            CameraState.Removed -> Removed { camera.dismissRemoved(); onLeave() }
        }
    }
}

@Composable
private fun EnterCode(camera: CameraViewModel, onLeave: () -> Unit) {
    val context = LocalContext.current
    var scanning by rememberSaveable { mutableStateOf(false) }
    var denied by rememberSaveable { mutableStateOf(false) }
    var code by rememberSaveable { mutableStateOf("") }
    val hasCamera = Job.Camera in camera.jobs
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        scanning = granted
        denied = !granted
        if (!granted) camera.typingCode = true
    }

    Text("Pair this phone", style = MaterialTheme.typography.headlineMedium)
    Text("On the owner's phone, tap \"Add phone\".", textAlign = TextAlign.Center)

    if (camera.typingCode || !hasCamera) {
        if (denied) Text("Camera access was refused, so type the code instead.", textAlign = TextAlign.Center)
        OutlinedTextField(
            value = code,
            onValueChange = { code = it },
            label = { Text("8-character code") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
            modifier = Modifier.fillMaxWidth(),
        )
        Button({ camera.useCode(code = code) }, Modifier.fillMaxWidth(), enabled = code.isNotBlank()) { Text("Continue") }
        if (hasCamera) TextButton({ camera.typingCode = false }) { Text("Scan the QR code instead") }
    } else if (scanning &&
        context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    ) {
        QrScanner({ camera.useCode(secret = it) }, Modifier.fillMaxWidth().height(360.dp))
        OutlinedButton({ camera.typingCode = true }) { Text("Type code instead") }
    } else {
        Text("NetProtect uses the camera to read the QR code.", textAlign = TextAlign.Center)
        Button({ ask.launch(Manifest.permission.CAMERA) }, Modifier.fillMaxWidth()) { Text("Scan QR code") }
        OutlinedButton({ camera.typingCode = true }, Modifier.fillMaxWidth()) { Text("Type code instead") }
    }
    TextButton(onLeave) { Text("Back") }
}

@Composable
private fun NamePhone(camera: CameraViewModel) {
    var name by rememberSaveable { mutableStateOf("") }
    var job by remember { mutableStateOf(camera.jobs.firstOrNull()) }

    Text("Name this phone", style = MaterialTheme.typography.headlineMedium)
    OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        SUGGESTED_NAMES.forEach { TextButton({ name = it }) { Text(it) } }
    }
    camera.jobs.forEach { option ->
        Row(Modifier.selectable(job == option) { job = option }, verticalAlignment = Alignment.CenterVertically) {
            RadioButton(job == option, null, Modifier.padding(12.dp))
            Text(option.label)
        }
    }
    if (camera.jobs.isEmpty()) Text("This phone has no working camera or motion sensor, so it can't be added.")
    Button({ job?.let { camera.join(name, it) } }, Modifier.fillMaxWidth(), enabled = !camera.busy && job != null) {
        Text("Join")
    }
    TextButton({ camera.startAgain() }, enabled = !camera.busy) { Text("Use a different code") }
}

@Composable
private fun Paired(state: CameraState.Paired, onLeave: () -> Unit) {
    Text(state.name, style = MaterialTheme.typography.headlineMedium)
    Text("Paired as ${Job.entries.firstOrNull { it.wireName == state.role }?.label?.lowercase() ?: state.role}")
    if (state.role == Job.Camera.wireName) {
        RecordingPanel(state.name)
    } else {
        SensorScreen()
        PhoneCondition()
    }
    TextButton(onLeave) { Text("Back") }
}

/** A removed phone stops recording, and keeps or deletes its footage as the user chooses. */
@Composable
private fun Removed(onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var recordings by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(Unit) {
        RecordingService.stop(context)
        if (SensorWish(context).wanted) SensorService.stop(context)
        delay(1_000) // Lets the last file finish.
        recordings = withContext(Dispatchers.IO) { RecordingStore.open(context).count() }
    }

    Text("The owner removed this phone from the household.", textAlign = TextAlign.Center)
    when (recordings) {
        null -> CircularProgressIndicator()
        0 -> Button(onDone) { Text("OK") }
        else -> {
            Text("Delete the recordings saved on this phone?", textAlign = TextAlign.Center)
            Button({
                scope.launch {
                    withContext(Dispatchers.IO) { RecordingStore.open(context).deleteAll() }
                    onDone()
                }
            }) { Text("Delete recordings") }
            OutlinedButton(onDone) { Text("Keep them") }
        }
    }
}
