package com.netprotect.app.pairing

import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.Executors

/** Shows the back camera and reports the secret from the first NetProtect QR code it sees. */
@Composable
fun QrScanner(onSecret: (String) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val report by rememberUpdatedState(onSecret)
    // TextureView mode stays inside its box; the default draws over the buttons around it.
    val view = remember {
        PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE }
    }

    DisposableEffect(owner) {
        val executor = Executors.newSingleThreadExecutor()
        val main = ContextCompat.getMainExecutor(context)
        val providers = ProcessCameraProvider.getInstance(context)
        var disposed = false
        var found = false
        val preview = Preview.Builder().build().apply { surfaceProvider = view.surfaceProvider }
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        analysis.setAnalyzer(executor) { image ->
            val secret = image.use { read(it) }?.let(::parseQrContent) ?: return@setAnalyzer
            main.execute {
                if (!found && !disposed) {
                    found = true
                    report(secret)
                }
            }
        }
        providers.addListener({
            if (!disposed) {
                providers.get().bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            }
        }, main)

        onDispose {
            disposed = true
            if (providers.isDone) providers.get().unbind(preview, analysis)
            executor.shutdown()
        }
    }

    AndroidView({ view }, modifier.clipToBounds())
}

private fun read(image: ImageProxy): String? {
    val plane = image.planes[0]
    // The last row may be shorter than the stride, so copy into a full-sized array.
    val bytes = ByteArray(plane.rowStride * image.height)
    plane.buffer.get(bytes, 0, minOf(plane.buffer.remaining(), bytes.size))
    return decodeQr(bytes, plane.rowStride, image.width, image.height)
}
