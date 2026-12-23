package com.netprotect.app.clips

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.google.firebase.Timestamp
import com.google.firebase.functions.FirebaseFunctionsException
import com.google.firebase.storage.StorageMetadata
import com.netprotect.app.createBackend
import com.netprotect.app.pairing.isDeviceUser
import com.netprotect.app.recording.RecordingDatabase
import kotlinx.coroutines.tasks.await
import java.io.File
import java.util.Date
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

private const val TAG = "Upload"
private const val CLIP_ID = "clipId"

/** The camera phone owner's choice. Wi-Fi only is the safe default. */
class UploadSettings(context: Context) {
    private val saved = context.getSharedPreferences("uploads", Context.MODE_PRIVATE)
    var wifiOnly: Boolean
        get() = saved.getBoolean("wifiOnly", true)
        set(value) = saved.edit().putBoolean("wifiOnly", value).apply()
}

private fun paired(context: Context) = context.getSharedPreferences("pairing", Context.MODE_PRIVATE).let {
    val household = it.getString("householdId", null)
    val device = it.getString("deviceId", null)
    if (household == null || device == null) null else household to device
}

/** Saves the clip's record as "waiting". Firestore keeps the write until there is a connection. */
fun announce(context: Context, clip: ClipRow) {
    val (household, device) = paired(context) ?: return
    val backend = createBackend(context)
    backend.db.document("households/$household/clips/${clip.clipId}").set(
        mapOf(
            "version" to 1,
            "clipId" to clip.clipId,
            "deviceId" to device,
            "eventId" to clip.eventId,
            "startedAt" to Timestamp(Date(clip.startedAtMs)),
            "durationSeconds" to clip.durationMs / 1000.0,
            "source" to "person",
            "uploadStatus" to "waiting",
            "expiresAt" to Timestamp(Date(clip.startedAtMs + KEEP_CLIP_MS)),
            "sizeBytes" to clip.sizeBytes,
            "thumbBytes" to clip.thumbBytes,
        ),
    ).addOnFailureListener { Log.w(TAG, "The server refused clip ${clip.clipId}", it) }
}

/**
 * Queues one upload. It is named after the clip, so it is never queued twice, and it survives
 * restarts. [replace] applies a changed network choice to a queued upload.
 */
fun queueUpload(context: Context, clipId: String, replace: Boolean = false) {
    val network = if (UploadSettings(context).wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
    val request = OneTimeWorkRequestBuilder<UploadWorker>()
        .setInputData(workDataOf(CLIP_ID to clipId))
        .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
        .build()
    val policy = if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
    WorkManager.getInstance(context).enqueueUniqueWork(clipId, policy, request)
}

class UploadWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val context = applicationContext
        val dao = RecordingDatabase.get(context).clips()
        val clip = inputData.getString(CLIP_ID)?.let(dao::clip) ?: return Result.success()
        if (clip.status !in setOf("waiting", "uploading")) return Result.success()
        val video = File(clipFolder(context), "${clip.clipId}.mp4")
        val picture = File(clipFolder(context), "${clip.clipId}.jpg")
        if (!video.exists() || !picture.exists()) {
            dao.setStatus(clip.clipId, "failed")
            return Result.success()
        }
        val backend = createBackend(context)
        val (household, _) = paired(context) ?: return Result.failure()
        // A phone that was removed or unpaired has nothing left to send to.
        if (!isDeviceUser(backend.auth.currentUser?.uid)) return Result.failure()

        return try {
            // The record must have reached the server, unless the owner has deleted it since.
            backend.db.waitForPendingWrites().await()
            suspend fun call(name: String) =
                backend.functions.getHttpsCallable(name).call(mapOf(CLIP_ID to clip.clipId)).await().getData() as Map<*, *>

            val answer = call("requestUpload")
            if (answer["limit"] == true) return Result.retry()
            if (answer["done"] != true) {
                dao.setStatus(clip.clipId, "uploading")
                val folder = backend.storage.reference.child("households/$household/clips")
                suspend fun send(file: File, type: String) = folder.child(file.name)
                    .putFile(Uri.fromFile(file), StorageMetadata.Builder().setContentType(type).build()).await()
                // The small picture goes first, so it is there as soon as possible.
                if (answer["thumbnail"] != true) send(picture, "image/jpeg")
                if (answer["video"] != true) send(video, "video/mp4")
                call("finishUpload")
            }
            dao.setStatus(clip.clipId, "uploaded")
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Upload of ${clip.clipId} failed", e)
            dao.tried(clip.clipId)
            val gone = (e as? FirebaseFunctionsException)?.code == FirebaseFunctionsException.Code.NOT_FOUND
            if (gone) {
                dao.setStatus(clip.clipId, "gone")
                Result.success()
            } else {
                Result.retry()
            }
        }
    }
}
