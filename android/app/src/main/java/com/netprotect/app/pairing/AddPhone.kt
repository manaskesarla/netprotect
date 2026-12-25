package com.netprotect.app.pairing

import android.graphics.Bitmap
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

data class PairingCode(val secret: String, val code: String, val expiresAtElapsedMs: Long)

/** The owner's screen with the QR code, typed code and countdown. */
@Composable
fun AddPhone(code: PairingCode?, busy: Boolean, onNewCode: () -> Unit, onDone: () -> Unit) {
    BlockScreenshots()
    LaunchedEffect(Unit) { onNewCode() }

    Text("On the old phone, tap \"Use as camera\" and scan this.", textAlign = TextAlign.Center)
    if (code == null) {
        if (busy) CircularProgressIndicator() else Button(onNewCode) { Text("Try again") }
    } else {
        var secondsLeft by remember(code) { mutableIntStateOf(secondsUntil(code.expiresAtElapsedMs)) }
        LaunchedEffect(code) {
            while (secondsLeft > 0) {
                delay(500)
                secondsLeft = secondsUntil(code.expiresAtElapsedMs)
            }
        }
        if (secondsLeft > 0) {
            val picture = remember(code) { qrBitmap(qrContent(code.secret)).asImageBitmap() }
            Image(picture, contentDescription = "Pairing QR code", Modifier.size(240.dp))
            Text("Or type this code")
            Text(code.code.chunked(4).joinToString(" "), style = MaterialTheme.typography.headlineMedium)
            Text("Expires in %d:%02d".format(secondsLeft / 60, secondsLeft % 60))
        } else {
            Text("This code has expired.")
            Button(onNewCode, enabled = !busy) { Text("New code") }
        }
    }
    TextButton(onDone) { Text("Done") }
}

private fun secondsUntil(elapsedMs: Long) =
    ((elapsedMs - android.os.SystemClock.elapsedRealtime()) / 1000).toInt().coerceAtLeast(0)

private fun qrBitmap(content: String): Bitmap {
    val matrix = qrMatrix(content)
    val pixels = IntArray(matrix.width * matrix.height) { i ->
        if (matrix.get(i % matrix.width, i / matrix.width)) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    }
    return Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.RGB_565)
}

/** Keeps the code out of screenshots, screen recordings and the app switcher. */
@Composable
private fun BlockScreenshots() {
    val window = LocalActivity.current?.window
    DisposableEffect(window) {
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}
