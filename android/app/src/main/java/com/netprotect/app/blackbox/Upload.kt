package com.netprotect.app.blackbox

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
import com.google.firebase.storage.StorageMetadata
import com.netprotect.app.createBackend
import com.netprotect.app.pairing.isDeviceUser
import kotlinx.coroutines.tasks.await
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

private const val CLIP_ID = "clipId"

fun blackBoxFolder(context: Context) = File(context.filesDir, "blackbox").apply { mkdirs() }

/** Sends one saved copy, still sealed. It is evidence and only a few megabytes, so any network will do. */
fun queueBlackBoxUpload(context: Context, clipId: String) {
    val request = OneTimeWorkRequestBuilder<BlackBoxUploadWorker>()
        .setInputData(workDataOf(CLIP_ID to clipId))
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
        .build()
    WorkManager.getInstance(context).enqueueUniqueWork(clipId, ExistingWorkPolicy.KEEP, request)
}

class BlackBoxUploadWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val clipId = inputData.getString(CLIP_ID) ?: return Result.success()
        val file = File(blackBoxFolder(applicationContext), "$clipId.bin")
        if (!file.exists()) return Result.success()
        val backend = createBackend(applicationContext)
        val household = applicationContext.getSharedPreferences("pairing", Context.MODE_PRIVATE)
            .getString("householdId", null)
        if (household == null || !isDeviceUser(backend.auth.currentUser?.uid)) return Result.failure()
        return try {
            send(backend, household, clipId, file)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("BlackBoxUpload", "Upload of $clipId failed", e)
            Result.retry()
        }
    }
}

/** Also used by tests, with another phone's sign-in. */
suspend fun send(backend: com.netprotect.app.Backend, household: String, clipId: String, file: File): androidx.work.ListenableWorker.Result {
    backend.db.waitForPendingWrites().await()
    suspend fun call(name: String) =
        backend.functions.getHttpsCallable(name).call(mapOf(CLIP_ID to clipId)).await().getData() as Map<*, *>
    val answer = call("requestUpload")
    if (answer["limit"] == true) return androidx.work.ListenableWorker.Result.retry()
    if (answer["done"] != true) {
        if (answer["video"] != true) {
            backend.storage.reference.child("households/$household/clips/$clipId.bin").putFile(
                Uri.fromFile(file),
                StorageMetadata.Builder().setContentType("application/octet-stream").build(),
            ).await()
        }
        call("finishUpload")
    }
    file.delete()
    return androidx.work.ListenableWorker.Result.success()
}
