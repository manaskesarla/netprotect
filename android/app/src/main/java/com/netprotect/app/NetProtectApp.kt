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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.netprotect.app.account.AccountScreens

enum class Screen { Start, Camera, Viewer, House }

@Composable
fun NetProtectApp(startAt: Screen = Screen.Start) {
    var screen by rememberSaveable { mutableStateOf(startAt) }
    BackHandler(enabled = screen != Screen.Start) {
        screen = if (screen == Screen.House) Screen.Viewer else Screen.Start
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
                    }
                    Screen.Camera -> {
                        Text(stringResource(R.string.camera_placeholder), textAlign = TextAlign.Center)
                        Button({ screen = Screen.Start }) { Text(stringResource(R.string.back)) }
                    }
                    Screen.Viewer -> AccountScreens(
                        onLeave = { screen = Screen.Start },
                        onShowHouse = { screen = Screen.House },
                    )
                    Screen.House -> {
                        HouseView(Modifier.weight(1f).fillMaxWidth())
                        Button({ screen = Screen.Viewer }) { Text(stringResource(R.string.back)) }
                    }
                }
            }
        }
    }
}
