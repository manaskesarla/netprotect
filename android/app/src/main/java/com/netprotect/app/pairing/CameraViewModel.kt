package com.netprotect.app.pairing

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.functions.FirebaseFunctionsException
import com.netprotect.app.createBackend
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

/** A paired phone signs in with an ID of this shape, never with the owner's account. */
fun isDeviceUser(uid: String?) = uid?.startsWith("device_") == true

sealed interface CameraState {
    data object Loading : CameraState
    data object OwnerSignedIn : CameraState
    data object NotPaired : CameraState
    /** A code has been scanned or typed; the phone needs a name and a job. */
    data class Naming(val secret: String? = null, val code: String? = null) : CameraState
    data class Paired(val name: String, val role: String) : CameraState
    data object Removed : CameraState
}

class CameraViewModel(application: Application) : AndroidViewModel(application) {
    private val backend = createBackend(application)
    private var listener: ListenerRegistration? = null
    private var devicePath: String? = null

    var state: CameraState by mutableStateOf(CameraState.Loading)
        private set
    var busy by mutableStateOf(false)
        private set
    var error: String? by mutableStateOf(null)
        private set
    /** Remembered so that "Use a different code" returns to the typing box. */
    var typingCode by mutableStateOf(false)

    val jobs: List<Job> = application.packageManager.let {
        availableJobs(
            it.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY),
            it.hasSystemFeature(PackageManager.FEATURE_SENSOR_ACCELEROMETER),
        )
    }

    fun refresh() {
        if (busy || state == CameraState.Removed) return
        val user = backend.auth.currentUser
        when {
            user == null -> if (state !is CameraState.Naming) state = CameraState.NotPaired
            !isDeviceUser(user.uid) -> state = CameraState.OwnerSignedIn
            listener == null -> run { watch() }
        }
    }

    fun useCode(secret: String? = null, code: String? = null) {
        error = null
        state = CameraState.Naming(secret, code?.trim())
    }

    fun startAgain() {
        error = null
        state = CameraState.NotPaired
    }

    fun join(name: String, job: Job) {
        val naming = state as? CameraState.Naming ?: return
        if (name.isBlank()) { error = "Give this phone a name."; return }
        run {
            val request = buildMap {
                naming.secret?.let { put("secret", it) }
                naming.code?.let { put("code", it) }
                put("installationId", installationId())
                put("name", name.trim())
                put("role", job.wireName)
            }
            val reply = backend.functions.getHttpsCallable("redeemPairingCode").call(request).await()
            val token = (reply.getData() as Map<*, *>)["token"] as String
            backend.auth.signInWithCustomToken(token).await()
            watch()
        }
    }

    /** Tells the owner this phone is still there. Called while the camera screen is visible. */
    fun heartbeat() {
        val path = devicePath ?: return
        backend.db.document(path).update(mapOf("status" to "online", "lastSeenAt" to FieldValue.serverTimestamp()))
    }

    fun dismissRemoved() {
        state = CameraState.NotPaired
    }

    private suspend fun watch() {
        val claims = backend.auth.currentUser!!.getIdToken(false).await().claims
        val path = "households/${claims["householdId"]}/devices/${claims["deviceId"]}"
        devicePath = path
        listener = backend.db.document(path).addSnapshotListener { snapshot, failure ->
            when {
                failure?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED -> leave()
                snapshot == null -> Unit
                snapshot.getBoolean("active") == false -> leave()
                snapshot.exists() -> {
                    val first = state !is CameraState.Paired
                    state = CameraState.Paired(snapshot.getString("name").orEmpty(), snapshot.getString("role").orEmpty())
                    if (first) heartbeat()
                }
                !snapshot.metadata.isFromCache -> leave()
            }
        }
    }

    /** The owner removed this phone: stop, forget the household and go back to the start. */
    private fun leave() {
        if (devicePath == null) return
        stopWatching()
        state = CameraState.Removed
        backend.auth.signOut()
        viewModelScope.launch { runCatching { backend.clearSavedData() } }
    }

    private fun stopWatching() {
        listener?.remove()
        listener = null
        devicePath = null
    }

    /** Lets the server recognise this installation if the reply to "join" is lost. */
    private fun installationId(): String {
        val preferences = getApplication<Application>().getSharedPreferences("pairing", Context.MODE_PRIVATE)
        return preferences.getString("installationId", null) ?: UUID.randomUUID().toString()
            .also { preferences.edit().putString("installationId", it).apply() }
    }

    private fun run(work: suspend () -> Unit) {
        busy = true
        error = null
        viewModelScope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: FirebaseFunctionsException) {
                Log.w("CameraViewModel", "Pairing failed: ${e.code}")
                error = if (e.code == FirebaseFunctionsException.Code.INTERNAL ||
                    e.code == FirebaseFunctionsException.Code.UNAVAILABLE
                ) {
                    "Couldn't reach the server. Check the internet connection and try again."
                } else {
                    e.message
                }
            } catch (e: Exception) {
                Log.w("CameraViewModel", "Unexpected failure", e)
                error = "Couldn't reach the server. Check the internet connection and try again."
            } finally {
                busy = false
            }
        }
    }

    override fun onCleared() = stopWatching()
}
