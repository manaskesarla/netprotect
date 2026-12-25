package com.netprotect.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.netprotect.app.alerts.AlertRequests
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.netprotect.app.account.AccountScreens
import com.netprotect.app.impact.ImpactScreen
import com.netprotect.app.live.LiveScreen
import com.netprotect.app.house.ExampleScreen
import com.netprotect.app.house.HouseScreen
import com.netprotect.app.clips.FootageScreen
import com.netprotect.app.clips.TimelineScreen
import com.netprotect.app.pairing.CameraScreens

enum class Screen { Start, Camera, Viewer, House, Live, Timeline, Footage, Impact, Example }

private val VIEWER_PAGES = setOf(Screen.House, Screen.Live, Screen.Timeline, Screen.Footage, Screen.Impact)

@Composable
fun NetProtectApp(startAt: Screen = Screen.Start) {
    /** The camera a tapped figure asked for. */
    var watch by rememberSaveable { mutableStateOf<String?>(null) }
    var screen by rememberSaveable { mutableStateOf(startAt) }
    // A tapped alert opens the viewer, unless this phone is busy being a camera.
    LaunchedEffect(AlertRequests.eventId) {
        if (AlertRequests.eventId != null && screen != Screen.Camera) screen = Screen.Viewer
    }
    BackHandler(enabled = screen != Screen.Start) {
        screen = if (screen in VIEWER_PAGES) Screen.Viewer else Screen.Start
    }

    MaterialTheme {
        Surface(Modifier.fillMaxSize()) {
            Column(
                Modifier.safeDrawingPadding().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                when (screen) {
                    Screen.Start -> {
                        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge)
                        Button({ screen = Screen.Camera }, Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.use_as_camera))
                        }
                        OutlinedButton({ screen = Screen.Viewer }, Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.use_as_viewer))
                        }
                        TextButton({ screen = Screen.Example }) { Text(stringResource(R.string.see_example)) }
                    }
                    Screen.Camera -> CameraScreens(onLeave = { screen = Screen.Start })
                    Screen.Viewer -> AccountScreens(
                        onLeave = { screen = Screen.Start },
                        onShowHouse = { screen = Screen.House },
                        onWatch = { watch = null; screen = Screen.Live },
                        onTimeline = { screen = Screen.Timeline },
                        onFootage = { screen = Screen.Footage },
                        onImpact = { screen = Screen.Impact },
                    )
                    Screen.Timeline -> TimelineScreen({ screen = Screen.Viewer }, Modifier.weight(1f))
                    Screen.Footage -> FootageScreen({ screen = Screen.Viewer }, Modifier.weight(1f))
                    Screen.Impact -> ImpactScreen({ screen = Screen.Viewer }, Modifier.weight(1f))
                    Screen.Live -> LiveScreen({ screen = Screen.Viewer; watch = null }, Modifier.weight(1f), first = watch)
                    Screen.Example -> {
                        ExampleScreen(Modifier.weight(1f).fillMaxWidth())
                        Button({ screen = Screen.Start }) { Text(stringResource(R.string.back)) }
                    }
                    Screen.House -> {
                        HouseScreen(Modifier.weight(1f).fillMaxWidth(), onOpenCamera = { watch = it; screen = Screen.Live })
                        Button({ screen = Screen.Viewer }) { Text(stringResource(R.string.back)) }
                    }
                }
            }
        }
    }
}
