package com.netprotect.app.recording

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.netprotect.app.blackbox.Protecting
import com.netprotect.app.blackbox.Storing
import com.netprotect.app.detect.greyFrame
import com.netprotect.app.health.HealthState
import java.nio.ByteBuffer
import com.netprotect.app.health.PhoneHealth
import com.netprotect.app.live.LiveSender
import com.netprotect.app.detect.PersonWatch
import com.netprotect.app.clips.ClipMaker
import com.netprotect.app.detect.Sensitivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

private const val TAG = "RecordingService"
private const val ACTION_START = "com.netprotect.app.START_RECORDING"
private const val ACTION_STOP = "com.netprotect.app.STOP_RECORDING"
private const val EXTRA_ROTATION = "rotation"
private const val CHECK_EVERY_MS = 5_000L
private const val STALLED_AFTER_MS = 10_000L

/** Records from Start until Stop, with the screen on or off. Works without internet. */
class RecordingService : LifecycleService() {
    private val main = Handler(Looper.getMainLooper())
    private val disk = Executors.newSingleThreadExecutor()
    private val restarts = RestartBudget()
    private val store by lazy { RecordingStore.open(this) }

    private var provider: ProcessCameraProvider? = null
    private var preview: Preview? = null
    private var analysis: ImageAnalysis? = null
    private val frames = Executors.newSingleThreadExecutor()
    @Volatile private var live: LiveSender? = null
    @Volatile private var people: PersonWatch? = null
    private var camera: Camera? = null
    private var recorder: SegmentRecorder? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastProgressAt = 0L
    private var rotation = Surface.ROTATION_0

    private var link: DeviceLink? = null
    @Volatile private var box: Protecting? = null
    private var storing: Storing? = null
    private var video = NORMAL_VIDEO
    private var watchingHealth = false
    private val status get() = RecordingStatus.current.value

    override fun onCreate() {
        super.onCreate()
        // Not "immediate": a reading taken while starting or stopping is handled afterwards.
        lifecycleScope.launch(Dispatchers.Main) { PhoneHealth.current.collect { react(it.state) } }
    }

    /** Lowers the quality of a hot phone, and stops one that is too hot. */
    private fun react(health: HealthState) {
        if (status.state != RecordingState.Starting && status.state != RecordingState.Recording) return
        if (health == HealthState.TooHot) {
            stopForHeat()
            return
        }
        val wanted = if (health == HealthState.Hot) COOL_VIDEO else NORMAL_VIDEO
        if (wanted == video) return
        video = wanted
        // Closing finishes the current file; the next one uses the new settings.
        closeCamera()
        openCamera()
    }

    /** Saves the file and stops the camera. Only the user can start it again. */
    private fun stopForHeat() {
        if (!move(RecordingEvent.Fail, "Recording stopped: this phone is too hot.")) return
        RecordingWish(this).stoppedForHeat = true
        closeCamera()
        showResumeNotice(
            this,
            "Let it cool down, out of the sun and away from fabric.",
            "Recording stopped: phone is too hot",
        )
        PhoneHealth.check(urgent = true) // Tells the owner before this service goes quiet.
        finish()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_START -> start(intent.getIntExtra(EXTRA_ROTATION, Surface.ROTATION_0))
            ACTION_STOP -> stop()
            // Android restarted us after a crash or to reclaim memory.
            else -> {
                if (RecordingWish(this).wanted) showResumeNotice(this, "NetProtect was stopped.")
                stopSelf()
            }
        }
        return START_STICKY
    }

    private fun start(displayRotation: Int) {
        // Must be called for every start request, even one that is then ignored.
        try {
            ServiceCompat.startForeground(
                this,
                RECORDING_NOTICE,
                recordingNotice(this, status),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0,
            )
        } catch (e: RuntimeException) {
            Log.w(TAG, "Android refused to start the camera service", e)
            showResumeNotice(this, "Open NetProtect to start the camera.")
            stopSelf()
            return
        }
        if (!move(RecordingEvent.Start, startedAt = SystemClock.elapsedRealtime())) return

        rotation = displayRotation
        watchHealth()
        val health = PhoneHealth.current.value.state
        if (health == HealthState.TooHot) {
            stopForHeat()
            return
        }
        video = if (health == HealthState.Hot) COOL_VIDEO else NORMAL_VIDEO
        RecordingWish(this).stoppedForHeat = false
        RecordingWish(this).wanted = true
        clearResumeNotice(this)
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "netprotect:recording")
            .apply { acquire() }

        val app = applicationContext
        people = PersonWatch.open(this)?.also { watch ->
            watch.onVisit = { change -> ClipMaker.run(app) { visit(change) } }
        }
        box = Protecting.open(this)
        storing = Storing.open(this)
        link = DeviceLink.open(
            this,
            onMoving = { box?.pausedUntilMs = it },
            onSensitivity = { people?.sensitivity = Sensitivity.of(it) },
            // The owner removed this phone.
            onRemoved = { stop() },
        )
        live = LiveSender.open(this)
        disk.execute {
            store.repair()
            // Finishes clips that were cut short by a restart.
            ClipMaker.run(app) { make(stopped = true) }
            main.post { openCamera() }
        }
    }

    private fun openCamera() {
        if (status.state != RecordingState.Starting && status.state != RecordingState.Recording) return
        lastProgressAt = SystemClock.elapsedRealtime()
        val providers = ProcessCameraProvider.getInstance(this)
        providers.addListener({
            if (status.state != RecordingState.Starting && status.state != RecordingState.Recording) return@addListener
            try {
                bind(providers.get())
                main.removeCallbacks(check)
                main.postDelayed(check, CHECK_EVERY_MS)
            } catch (e: Exception) {
                recover(e)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun bind(cameras: ProcessCameraProvider) {
        provider = cameras
        val wanted = preferredSize()
        val next = Preview.Builder()
            .setTargetFrameRate(Range(video.frameRate, video.frameRate))
            .setTargetRotation(rotation)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(wanted, ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
                    )
                    .build(),
            )
            .build()
        val executor = ContextCompat.getMainExecutor(this)
        next.setSurfaceProvider(executor) { request ->
            closeRecorder()
            try {
                val size = request.resolution
                val created = SegmentRecorder(store.folder, size.width, size.height, video, listener)
                recorder = created
                request.setTransformationInfoListener(executor) {
                    created.rotationDegrees = it.rotationDegrees
                    // For the coverage map. The sensor lies on its side when the phone is upright.
                    ViewAngleStore(this).angles = backCameraAngles(this, portrait = it.rotationDegrees % 180 != 0)
                }
                // The camera may still be writing until it says it is done.
                request.provideSurface(created.surface, executor) { created.surface.release() }
            } catch (e: Exception) {
                request.willNotProvideSurface()
                recover(e)
            }
        }
        cameras.unbindAll()
        camera = try {
            val pictures = analysisFrames()
            cameras.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, next, pictures)
                .also { analysis = pictures }
        } catch (e: IllegalArgumentException) {
            // A phone that can't do both keeps recording and goes without live view.
            Log.w(TAG, "No live view or person detection on this camera", e)
            people?.unavailable()
            cameras.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, next)
        }
        preview = next
    }

    @Volatile private var lookedAt = 0L

    /** Small frames for live view and person detection, dropped rather than queued when busy. */
    private fun analysisFrames() = ImageAnalysis.Builder()
        .setTargetRotation(rotation)
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .setResolutionSelector(
            ResolutionSelector.Builder()
                .setResolutionStrategy(
                    ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
                )
                .build(),
        )
        .build()
        .apply {
            setAnalyzer(frames) { image ->
                image.use {
                    live?.frame(it)
                    people?.frame(it)
                    box?.let { protecting ->
                        val now = SystemClock.elapsedRealtime()
                        if (now - lookedAt >= 500) {
                            lookedAt = now
                            protecting.picture(greyFrame(it))
                        }
                    }
                }
            }
        }

    /** 1280x720, or 640x480 on a weak phone or one whose encoder can't manage more. */
    private fun preferredSize(): Size {
        val memory = ActivityManager.MemoryInfo()
        getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 1280, 720)
        val capable = memory.totalMem >= 2_500_000_000L &&
            MediaCodecList(MediaCodecList.REGULAR_CODECS).findEncoderForFormat(format) != null
        return if (capable) Size(1280, 720) else Size(640, 480)
    }

    private val listener = object : SegmentRecorder.Listener {
        override fun beforeNewFile() = store.makeRoom()

        override fun onFormat(format: MediaFormat, width: Int, height: Int, rotation: Int) {
            box?.format(format, width, height, rotation)
        }

        override fun onFrame(data: ByteBuffer, keyframe: Boolean, timeUs: Long) {
            box?.frame(data, keyframe, timeUs)
        }

        override fun onFileComplete(segment: Segment) {
            store.add(segment)
            ClipMaker.run(applicationContext) { make() }
        }

        override fun onStorageFull() {
            main.post { fail("Not enough free space to record. Delete other files on this phone.") }
        }

        override fun onError(error: Exception) {
            main.post { recover(error) }
        }
    }

    /** Notices the first frame, and restarts a camera that is open but produces nothing. */
    private val check = object : Runnable {
        override fun run() {
            if (status.state != RecordingState.Starting && status.state != RecordingState.Recording) return
            val now = SystemClock.elapsedRealtime()
            val frameAt = recorder?.lastFrameAt ?: 0
            if (frameAt > lastProgressAt) {
                lastProgressAt = frameAt
                move(RecordingEvent.Started)
                if (status.message != null) show(status.copy(message = null))
            }
            val cameraState = camera?.cameraInfo?.cameraState?.value
            if (cameraState != null && cameraState.type != CameraState.Type.OPEN) {
                // Another app has the camera. CameraX reopens it when it is free.
                lastProgressAt = now
                show(status.copy(message = "Waiting for the camera."))
            } else if (now - lastProgressAt > STALLED_AFTER_MS) {
                recover(IllegalStateException("No video for ${STALLED_AFTER_MS / 1000} seconds"))
                return
            }
            main.postDelayed(this, if (status.state == RecordingState.Starting) 500 else CHECK_EVERY_MS)
        }
    }

    private fun recover(error: Exception) {
        if (status.state != RecordingState.Starting && status.state != RecordingState.Recording) return
        Log.w(TAG, "Recording problem", error)
        closeCamera()
        if (restarts.allow(SystemClock.elapsedRealtime())) {
            show(status.copy(message = "Restarting the camera."))
            main.postDelayed({ openCamera() }, 1_000)
        } else {
            fail("The camera or video encoder keeps failing.")
        }
    }

    /** Gives up, but remembers that the user wanted to record. */
    private fun fail(message: String) {
        if (!move(RecordingEvent.Fail, message)) return
        closeCamera()
        showResumeNotice(this, message)
        finish()
    }

    private fun stop() {
        RecordingWish(this).wanted = false
        clearResumeNotice(this)
        if (status.state == RecordingState.Error) move(RecordingEvent.Stop)
        if (!move(RecordingEvent.Stop)) {
            if (status.state == RecordingState.Idle) stopSelf()
            return
        }
        closeCamera()
        move(RecordingEvent.Stopped)
        finish()
    }

    private fun closeCamera() {
        main.removeCallbacksAndMessages(null)
        preview?.let { provider?.unbind(it) }
        preview = null
        analysis?.let { provider?.unbind(it) }
        analysis = null
        camera = null
        closeRecorder()
    }

    private fun closeRecorder() {
        recorder?.stop()
        recorder = null
    }

    private fun watchHealth() {
        if (watchingHealth) return
        watchingHealth = true
        PhoneHealth.hold(this)
    }

    private fun stopWatchingHealth() {
        if (!watchingHealth) return
        watchingHealth = false
        PhoneHealth.release()
    }

    private fun stopLive() {
        live?.close(LiveSender.reasonFor(PhoneHealth.current.value.state))
        live = null
    }

    private fun stopWatchingForPeople() {
        val app = applicationContext
        // The last file is finished by now, so clips still waiting can be cut.
        people?.close { ClipMaker.run(app) { make(stopped = true) } }
        people = null
    }

    private fun finish() {
        stopWatchingForPeople()
        stopLive()
        stopWatchingHealth()
        // Recording ended on purpose or for a reason already reported, so it isn't tampering.
        box?.close()
        box = null
        storing?.close()
        storing = null
        link?.close()
        link = null
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun move(event: RecordingEvent, message: String? = null, startedAt: Long? = null): Boolean {
        val next = nextState(status.state, event) ?: return false
        val changed = RecordingStatus(next, startedAt ?: status.startedAtElapsedMs, message)
        RecordingStatus.current.value = changed
        if (next == RecordingState.Recording) {
            getSystemService(NotificationManager::class.java).notify(RECORDING_NOTICE, recordingNotice(this, changed))
        }
        return true
    }

    private fun show(changed: RecordingStatus) {
        if (changed == status) return
        RecordingStatus.current.value = changed
        getSystemService(NotificationManager::class.java).notify(RECORDING_NOTICE, recordingNotice(this, changed))
    }

    override fun onDestroy() {
        closeCamera()
        stopWatchingForPeople()
        stopLive()
        stopWatchingHealth()
        link?.close()
        box?.close()
        storing?.close()
        wakeLock?.takeIf { it.isHeld }?.release()
        disk.shutdown()
        frames.shutdown()
        // A service destroyed while recording must not leave the screen saying it records.
        if (status.state != RecordingState.Error) RecordingStatus.current.value = RecordingStatus()
        super.onDestroy()
    }

    companion object {
        fun start(context: Context, rotation: Int) = ContextCompat.startForegroundService(
            context,
            Intent(context, RecordingService::class.java).setAction(ACTION_START).putExtra(EXTRA_ROTATION, rotation),
        )

        fun stop(context: Context) {
            context.startService(Intent(context, RecordingService::class.java).setAction(ACTION_STOP))
        }
    }
}
