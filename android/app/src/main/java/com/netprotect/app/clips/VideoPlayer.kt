package com.netprotect.app.clips

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import java.io.File

/** Play, pause and seek, with speed in the settings button and a full screen button. */
@Composable
fun VideoPlayer(
    video: File,
    onFullScreen: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    /** Told where playback is, several times a second. */
    onPosition: ((Long) -> Unit)? = null,
) {
    val context = LocalContext.current
    val player = remember(video) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(video)))
            prepare()
            playWhenReady = true
        }
    }
    if (onPosition != null) {
        LaunchedEffect(player) {
            while (true) {
                onPosition(player.currentPosition)
                delay(200)
            }
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    LifecycleStartEffect(player) { onStopOrDispose { player.pause() } }
    AndroidView(
        factory = { PlayerView(it) },
        modifier = modifier.clipToBounds(),
        update = {
            it.player = player
            it.setFullscreenButtonClickListener(onFullScreen)
        },
        onRelease = { it.player = null },
    )
}
