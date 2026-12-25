package com.netprotect.app.live

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.netprotect.app.account.AccountState
import com.netprotect.app.account.AccountViewModel
import com.netprotect.app.createBackend
import com.netprotect.app.health.HealthState
import com.netprotect.app.health.OFFLINE_AFTER_MS
import com.netprotect.app.health.summary
import com.netprotect.app.pairing.Job
import com.netprotect.app.pairing.PHONE_LIMIT
import com.netprotect.app.pairing.Phone
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import java.text.DateFormat
import java.util.Date

/** All cameras in a grid; tapping one shows it alone in higher quality and pauses the others. */
@Composable
fun LiveScreen(
    onLeave: () -> Unit,
    modifier: Modifier = Modifier,
    /** A camera to show alone straight away. */
    first: String? = null,
    account: AccountViewModel = viewModel(),
) {
    val home = account.state as? AccountState.Home
    if (home == null) {
        CircularProgressIndicator()
        return
    }
    val window = LocalView.current
    DisposableEffect(Unit) {
        window.keepScreenOn = true
        onDispose { window.keepScreenOn = false }
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }

    val cameras = account.phones.filter { it.role == Job.Camera.wireName }.take(PHONE_LIMIT)
    var openId by rememberSaveable { mutableStateOf(first) }
    val open = cameras.firstOrNull { it.id == openId }
    var whole by rememberSaveable { mutableStateOf(true) }
    var fullScreen by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = open != null) { openId = null; fullScreen = false }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (open == null) {
            Text("Live view", style = MaterialTheme.typography.headlineMedium)
            if (cameras.isEmpty()) Text("No cameras added yet.")
            // Only tiles on screen are composed, so only they stream.
            LazyVerticalGrid(
                GridCells.Adaptive(160.dp),
                Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(cameras, key = { it.id }) { phone ->
                    Column(Modifier.clickable { openId = phone.id }) {
                        Camera(home.householdId, phone, Quality.Grid, now, whole = false)
                        TextButton({ openId = phone.id }) { Text("Watch ${phone.name}") }
                    }
                }
            }
            Button(onLeave) { Text("Back") }
        } else {
            if (!fullScreen) Text(open.name, style = MaterialTheme.typography.headlineMedium)
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Camera(home.householdId, open, Quality.Single, now, whole)
            }
            if (!fullScreen) Text(DateFormat.getDateTimeInstance().format(Date(now)))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton({ fullScreen = !fullScreen }) { Text(if (fullScreen) "Exit full screen" else "Full screen") }
                TextButton({ whole = !whole }) { Text(if (whole) "Fill" else "Fit") }
                TextButton({ openId = null; fullScreen = false }) { Text("All cameras") }
            }
        }
    }
}

/** One camera's picture, or why there is none. */
@Composable
private fun Camera(householdId: String, phone: Phone, quality: Quality, now: Long, whole: Boolean) {
    val offline = phone.status == "offline" || phone.lastSeenMs == null || now - phone.lastSeenMs > OFFLINE_AFTER_MS
    val tooHot = phone.health?.stoppedForHeat == true || phone.health?.state == HealthState.TooHot
    val shape = if (quality == Quality.Grid) Modifier.fillMaxWidth().aspectRatio(4f / 3) else Modifier.fillMaxSize()
    // The video surface would otherwise blank what surrounds it.
    Box(shape.clipToBounds().background(Color.Black), contentAlignment = Alignment.Center) {
        if (offline || tooHot) {
            val time = { ms: Long -> DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(ms)) }
            Text(
                "${phone.name}: ${summary(phone, now, time).headline}",
                color = Color.White,
                textAlign = TextAlign.Center,
            )
        } else {
            Stream(householdId, phone, quality, whole)
        }
    }
}

@Composable
private fun Stream(householdId: String, phone: Phone, quality: Quality, whole: Boolean) {
    val context = LocalContext.current
    val session = remember(householdId, phone.id, quality) {
        LiveSession(context.applicationContext, createBackend(context), householdId, phone.id, quality)
    }
    // Ends as soon as the viewer leaves, so the camera stops sending.
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(session, owner) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            session.start()
            try {
                awaitCancellation()
            } finally {
                session.close()
            }
        }
    }
    val view by session.view.collectAsState()

    AndroidView(
        factory = { SurfaceViewRenderer(it).apply { init(Rtc.egl.eglBaseContext, null) } },
        modifier = Modifier.fillMaxSize(),
        update = {
            it.setScalingType(
                if (whole) RendererCommon.ScalingType.SCALE_ASPECT_FIT else RendererCommon.ScalingType.SCALE_ASPECT_FILL,
            )
            session.screen = it
            it.requestLayout()
        },
        onRelease = {
            session.screen = null
            it.release()
        },
    )

    val label = when (view.state) {
        LiveState.Connecting -> "Connecting…"
        LiveState.Live -> listOfNotNull(
            "● LIVE",
            view.relayed?.let { if (it) "through relay" else "direct" },
            view.fps?.let { "$it fps" },
        ).joinToString(" · ")
        LiveState.Reconnecting -> "Reconnecting. This picture is not live."
        LiveState.Failed -> view.message.orEmpty()
    }
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .align(if (view.state == LiveState.Live) Alignment.TopStart else Alignment.Center)
                .background(Color.Black.copy(alpha = 0.6f))
                .padding(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(label, color = Color.White, textAlign = TextAlign.Center)
            if (view.state == LiveState.Failed) TextButton(session::retry) { Text("Try again") }
        }
    }
}
