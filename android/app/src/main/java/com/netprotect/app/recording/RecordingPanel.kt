package com.netprotect.app.recording

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowManager
import android.app.Activity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Switch
import com.netprotect.app.blackbox.BlackBoxStatus
import com.netprotect.app.createBackend
import com.netprotect.app.pairing.isDeviceUser
import com.netprotect.app.clips.ClipMaker
import com.netprotect.app.clips.UploadSettings
import com.netprotect.app.clips.queueUpload
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.netprotect.app.health.HealthState
import com.netprotect.app.health.PhoneCondition
import com.netprotect.app.health.PhoneHealth
import com.netprotect.app.health.RESTART_BELOW_C
import com.netprotect.app.health.mayRestart
import com.netprotect.app.live.LiveSender
import com.netprotect.app.detect.Detection
import com.netprotect.app.detect.PersonWatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val DIM_AFTER_MS = 30_000L

/** Things a notification asked the screen to do. */
object RecordingRequests {
    var resume by mutableStateOf(false)
    var confirmStop by mutableStateOf(false)
}

private val neededPermissions = buildList {
    add(Manifest.permission.CAMERA)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
}.toTypedArray()

@Composable
fun RecordingPanel(phoneName: String) {
    val context = LocalContext.current
    val view = LocalView.current
    val status by RecordingStatus.current.collectAsState()
    val active = status.state == RecordingState.Starting || status.state == RecordingState.Recording
    var refused by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(phoneName) { RecordingWish(context).phoneName = phoneName }

    fun missing() = neededPermissions.filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
    fun startNow() {
        @Suppress("DEPRECATION") // The display of a view is null until it is attached.
        val rotation = view.display?.rotation ?: (context as Activity).windowManager.defaultDisplay.rotation
        RecordingService.start(context, rotation)
    }

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refused = missing().isNotEmpty()
        if (!refused) startNow()
    }
    fun permitThenStart() = if (missing().isEmpty()) startNow() else ask.launch(neededPermissions)
    var tooHot by remember { mutableStateOf(false) }
    var confirmHot by remember { mutableStateOf(false) }
    fun start() {
        val condition = PhoneHealth.current.value
        val stoppedForHeat = RecordingWish(context).stoppedForHeat
        tooHot = condition.state == HealthState.TooHot ||
            (stoppedForHeat && !mayRestart(condition.state, condition.reading?.temperature))
        when {
            tooHot -> Unit
            stoppedForHeat -> confirmHot = true
            else -> permitThenStart()
        }
    }

    LaunchedEffect(RecordingRequests.resume) {
        if (RecordingRequests.resume) {
            RecordingRequests.resume = false
            start()
        }
    }

    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PhoneCondition()
        if (tooHot && !active) {
            Text(
                "Still too hot to record. Wait until it is below ${RESTART_BELOW_C.toInt()} °C.",
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
        }
        status.message?.let { Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center) }
        if (active) {
            Recording(status)
        } else {
            val interrupted = remember(status) { RecordingWish(context).wanted }
            if (interrupted) Text("Recording was interrupted.")
            Text(
                "NetProtect needs the camera to record, and a notification so you can always see " +
                    "that it is recording. Sound is not recorded.",
                textAlign = TextAlign.Center,
            )
            Button(::start, Modifier.fillMaxWidth()) { Text(if (interrupted) "Resume recording" else "Start recording") }
            if (refused) {
                Text(
                    "Recording can't start without camera and notification access. " +
                        "Allow both in the app's settings.",
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
                OutlinedButton({
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                    )
                }) { Text("Open app settings") }
            }
        }
        Storage(active)
        Uploads()
        BatteryAdvice()
    }

    if (confirmHot) {
        AlertDialog(
            onDismissRequest = { confirmHot = false },
            title = { Text("Start recording again?") },
            text = {
                Text(
                    "This phone stopped because it was too hot. Check that it isn't swollen or damaged, " +
                        "and that it has open air around it.",
                )
            },
            confirmButton = { TextButton({ confirmHot = false; permitThenStart() }) { Text("Start again") } },
            dismissButton = { TextButton({ confirmHot = false }) { Text("Not now") } },
        )
    }

    if (RecordingRequests.confirmStop) {
        if (!active) {
            RecordingRequests.confirmStop = false
        } else {
            AlertDialog(
                onDismissRequest = { RecordingRequests.confirmStop = false },
                title = { Text("Stop recording?") },
                text = { Text("This phone will stop watching until you press Start again.") },
                confirmButton = {
                    TextButton({
                        RecordingRequests.confirmStop = false
                        RecordingService.stop(context)
                    }) { Text("Stop recording") }
                },
                dismissButton = { TextButton({ RecordingRequests.confirmStop = false }) { Text("Keep recording") } },
            )
        }
    }
}

@Composable
private fun Recording(status: RecordingStatus) {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            delay(500)
        }
    }
    DimAfterAWhile()

    if (status.state == RecordingState.Recording) {
        val seconds = (now - status.startedAtElapsedMs) / 1000
        Text("● Recording", color = Color(0xFFD50000), style = MaterialTheme.typography.headlineMedium)
        Text("%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60), style = MaterialTheme.typography.headlineMedium)
    } else {
        Text("Starting the camera…", style = MaterialTheme.typography.headlineMedium)
    }
    Text("You can turn the screen off. Recording carries on.", textAlign = TextAlign.Center)
    Protection()
    val detection by PersonWatch.current.collectAsState()
    if (detection == Detection.On) Text("Watching for people.")
    if (detection == Detection.Paused) Text("Person detection is paused.", color = MaterialTheme.colorScheme.error)
    val watching by LiveSender.watching.collectAsState()
    if (watching > 0) Text("Someone is watching live.")
    Button({ RecordingRequests.confirmStop = true }, Modifier.fillMaxWidth()) { Text("Stop") }
}

/** Whether another phone has a copy of the last 30 seconds. Only paired phones can have one. */
@Composable
private fun Protection() {
    val context = LocalContext.current
    if (!remember { isDeviceUser(createBackend(context).auth.currentUser?.uid) }) return
    val keeper by BlackBoxStatus.protectedBy.collectAsState()
    if (keeper != null) {
        Text("Protected: another phone has the last 30 seconds.")
    } else {
        Text(
            "Not protected. Another paired phone on this Wi-Fi must be recording or listening.",
            color = MaterialTheme.colorScheme.error,
            textAlign = TextAlign.Center,
        )
    }
}

/** Saves power and the screen. The phone's own timeout still turns the screen off. */
@Composable
private fun DimAfterAWhile() {
    val window = LocalActivity.current?.window ?: return
    fun brightness(value: Float) {
        window.attributes = window.attributes.apply { screenBrightness = value }
    }
    LaunchedEffect(Unit) {
        delay(DIM_AFTER_MS)
        brightness(0.01f)
    }
    DisposableEffect(Unit) {
        onDispose { brightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) }
    }
}

@Composable
private fun Storage(active: Boolean) {
    val context = LocalContext.current
    var hours by remember { mutableStateOf<Double?>(null) }
    LaunchedEffect(active) {
        hours = withContext(Dispatchers.IO) { RecordingStore.open(context).hoursThatFit() }
    }
    hours?.let {
        Text(
            if (it < 1) "Room for less than an hour of footage." else "Room for about ${it.toInt()} hours of footage.",
            textAlign = TextAlign.Center,
        )
    }
}

/** Whether clips may use mobile data, and how many are still to be sent. */
@Composable
private fun Uploads() {
    val context = LocalContext.current
    val settings = remember { UploadSettings(context) }
    var wifiOnly by remember { mutableStateOf(settings.wifiOnly) }
    val dao = remember { RecordingDatabase.get(context).clips() }
    val waiting by remember { dao.waitingCount() }.collectAsState(0)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Switch(wifiOnly, { chosen ->
            wifiOnly = chosen
            settings.wifiOnly = chosen
            val app = context.applicationContext
            ClipMaker.thread.execute {
                dao.clips().filter { it.status == "waiting" || it.status == "uploading" }
                    .forEach { queueUpload(app, it.clipId, replace = true) }
            }
        })
        Text("  Upload clips on Wi-Fi only")
    }
    if (waiting > 0) Text(if (waiting == 1) "1 clip is waiting to upload." else "$waiting clips are waiting to upload.")
}

/** Some phones stop background apps to save battery. */
@SuppressLint("BatteryLife")
@Composable
private fun BatteryAdvice() {
    val context = LocalContext.current
    val power = context.getSystemService(PowerManager::class.java)
    if (power.isIgnoringBatteryOptimizations(context.packageName)) return
    Text("Battery saving may stop long recordings. Set NetProtect to unrestricted.", textAlign = TextAlign.Center)
    TextButton({ context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }) {
        Text("Battery settings")
    }
}
