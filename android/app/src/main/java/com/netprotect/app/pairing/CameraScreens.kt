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

/** Camera mode: pair this phone, then show that it is connected. */
@Composable
fun CameraScreens(onLeave: () -> Unit, camera: CameraViewModel = viewModel()) {
    LaunchedEffect(Unit) { camera.refresh() }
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
            CameraState.NotPaired -> EnterCode(camera, onLeave)
            is CameraState.Naming -> NamePhone(camera)
            is CameraState.Paired -> Paired(camera, state, onLeave)
            CameraState.Removed -> {
                Text("The owner removed this phone from the household.", textAlign = TextAlign.Center)
                Button({ camera.dismissRemoved(); onLeave() }) { Text("OK") }
            }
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
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(job == option, { job = option })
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
private fun Paired(camera: CameraViewModel, state: CameraState.Paired, onLeave: () -> Unit) {
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                camera.heartbeat()
                delay(HEARTBEAT_MS)
            }
        }
    }
    Text(state.name, style = MaterialTheme.typography.headlineMedium)
    Text("Paired as ${Job.entries.firstOrNull { it.wireName == state.role }?.label?.lowercase() ?: state.role}")
    Text("Keep this screen open so the owner sees it as online. Recording arrives in step 3.", textAlign = TextAlign.Center)
    TextButton(onLeave) { Text("Back") }
}
