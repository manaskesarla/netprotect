package com.netprotect.cameratest

import android.Manifest
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Bundle
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import org.webrtc.EglBase
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoFrame
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

private const val TAG = "cameratest"
private const val REPORT_EVERY_MS = 10_000L
private const val DETECT_EVERY_MS = 500L

/**
 * Task 0.4: record, then add detection, then add live view, and log how the phone copes.
 * Results go to files/results.csv in the app's external files folder.
 */
class MainActivity : ComponentActivity() {
    private val main = Handler(Looper.getMainLooper())
    private val analysisThread = Executors.newSingleThreadExecutor()
    private val egl: EglBase by lazy { EglBase.create() }

    private var recorder: Recorder? = null
    private var detector: PersonDetector? = null
    private var live: Live? = null
    private var camera: ProcessCameraProvider? = null
    private var startedAt = 0L
    private var lastDetection = 0L
    private var lastFrames = 0
    private val detections = AtomicInteger()
    @Volatile private var inferenceMs = 0L
    @Volatile private var personScore = 0f

    private lateinit var status: TextView
    private lateinit var detectBox: CheckBox
    private lateinit var liveBox: CheckBox
    private lateinit var hostField: EditText

    private val results by lazy { File(getExternalFilesDir(null), "results.csv") }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        logCrashes()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(buildScreen())
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 0)
        } else if (intent.getBooleanExtra("start", false)) {
            // Lets a test run be started with adb. See docs/results/camera-test.md.
            detectBox.isChecked = intent.getBooleanExtra("detect", false)
            liveBox.isChecked = intent.getBooleanExtra("live", false)
            start()
        }
    }

    private fun buildScreen() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(48, 24, 48, 24)
        detectBox = CheckBox(context).apply { text = "Person detection, 2 per second" }
        liveBox = CheckBox(context).apply { text = "Live view on port $PORT (this phone: ${localAddress()})" }
        hostField = EditText(context).apply { hint = "Viewer only: camera phone's IP address" }
        status = TextView(context)
        addView(detectBox)
        addView(liveBox)
        addView(Button(context).apply { text = "Start camera test"; setOnClickListener { start() } })
        addView(Button(context).apply { text = "Stop"; setOnClickListener { stop() } })
        addView(hostField)
        addView(Button(context).apply { text = "Watch as viewer"; setOnClickListener { view() } })
        addView(status)
    }

    private fun start() {
        if (startedAt != 0L) return
        startedAt = SystemClock.elapsedRealtime()
        lastFrames = 0
        if (detectBox.isChecked) detector = PersonDetector(this)
        if (liveBox.isChecked) live = Live(this, egl).also { it.serve(::show) }

        val providers = ProcessCameraProvider.getInstance(this)
        providers.addListener({
            val provider = providers.get().also { camera = it }
            val preview = Preview.Builder().setResolutionSelector(closestTo(1280, 720)).build()
            preview.setSurfaceProvider(mainExecutor()) { request ->
                recorder?.stop()
                val size = request.resolution
                val next = Recorder(File(getExternalFilesDir(null), "recording.mp4"), size.width, size.height)
                recorder = next
                request.provideSurface(next.surface, mainExecutor()) {}
                append("# recording ${size.width}x${size.height}, detect=${detector != null}, live=${live != null}")
            }
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(closestTo(640, 480))
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(analysisThread, ::analyse)
            provider.unbindAll()
            provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
        }, mainExecutor())

        append("seconds,recordFps,droppedTotal,detectPerSecond,inferenceMs,personScore,liveFps,memoryMb,batteryC,batteryPercent,charging")
        main.postDelayed(::report, REPORT_EVERY_MS)
    }

    private fun analyse(image: ImageProxy) = image.use {
        live?.let { link ->
            val frame = VideoFrame(image.toI420(), image.imageInfo.rotationDegrees, image.imageInfo.timestamp)
            link.push(frame)
            frame.release()
        }
        val now = SystemClock.elapsedRealtime()
        val model = detector
        if (model != null && now - lastDetection >= DETECT_EVERY_MS) {
            lastDetection = now
            personScore = model.personScore(image)
            inferenceMs = SystemClock.elapsedRealtime() - now
            detections.incrementAndGet()
        }
    }

    private fun report() {
        if (startedAt == 0L) return
        live?.updateStats()
        val frames = recorder?.frames?.get() ?: 0
        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val temperature = (battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0
        val charging = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val seconds = REPORT_EVERY_MS / 1000.0
        append(
            listOf(
                (SystemClock.elapsedRealtime() - startedAt) / 1000,
                (frames - lastFrames) / seconds,
                recorder?.dropped?.get() ?: 0,
                detections.getAndSet(0) / seconds,
                inferenceMs,
                "%.2f".format(java.util.Locale.ROOT, personScore),
                live?.fps ?: 0.0,
                Debug.getPss() / 1024,
                temperature,
                level,
                charging,
            ).joinToString(","),
        )
        lastFrames = frames
        main.postDelayed(::report, REPORT_EVERY_MS)
    }

    private fun stop() {
        if (startedAt == 0L) return
        startedAt = 0L
        main.removeCallbacksAndMessages(null)
        camera?.unbindAll()
        // Let a frame that is being analysed finish before closing what it uses.
        analysisThread.submit {}.get()
        recorder?.stop()
        recorder = null
        detector?.close()
        detector = null
        live?.close()
        live = null
        append("# stopped")
    }

    private fun view() {
        val renderer = SurfaceViewRenderer(this).apply { init(egl.eglBaseContext, null) }
        val link = Live(this, egl).also { live = it }
        link.view(hostField.text.toString().trim(), { track -> track.addSink(renderer) }, ::show)
        setContentView(renderer)
    }

    private fun append(line: String) {
        Log.i(TAG, line)
        results.appendText(line + "\n")
        status.text = line
    }

    private fun show(error: Throwable) {
        Log.e(TAG, "live view failed", error)
        main.post { append("# live view failed: $error") }
    }

    private fun logCrashes() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            results.appendText("# CRASH on ${thread.name}: $error\n")
            previous?.uncaughtException(thread, error)
        }
    }

    private fun closestTo(width: Int, height: Int) = ResolutionSelector.Builder()
        .setResolutionStrategy(
            ResolutionStrategy(Size(width, height), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
        )
        .build()

    private fun mainExecutor() = androidx.core.content.ContextCompat.getMainExecutor(this)

    private fun localAddress() = NetworkInterface.getNetworkInterfaces().asSequence()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses.asSequence() }
        .filterIsInstance<Inet4Address>()
        .firstOrNull()?.hostAddress ?: "no network"

    override fun onDestroy() {
        stop()
        analysisThread.shutdown()
        super.onDestroy()
    }
}
