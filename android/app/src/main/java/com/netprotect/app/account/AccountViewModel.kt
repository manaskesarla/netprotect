package com.netprotect.app.account

import com.google.firebase.Timestamp
import java.util.Date
import android.app.Application
import android.net.ConnectivityManager
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.functions.FirebaseFunctionsException
import com.netprotect.app.createBackend
import com.netprotect.app.alerts.registerForAlerts
import com.netprotect.app.alerts.stopAlerts
import com.netprotect.app.clips.clearDownloads
import com.netprotect.app.house.HouseStore
import com.netprotect.app.detect.Sensitivity
import com.netprotect.app.health.HealthReport
import com.netprotect.app.health.HealthState
import com.netprotect.app.health.HouseEvent
import com.netprotect.app.pairing.PairingCode
import com.netprotect.app.pairing.Phone
import com.netprotect.app.pairing.isDeviceUser
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.tasks.await

sealed interface AccountState {
    data object Loading : AccountState
    data object SignedOut : AccountState
    data class Unverified(val email: String) : AccountState
    data object NeedsHousehold : AccountState
    data class Home(val householdId: String, val name: String, val offline: Boolean) : AccountState
}

class AccountViewModel(application: Application) : AndroidViewModel(application) {
    private val backend = createBackend(application)
    private val listeners = mutableListOf<ListenerRegistration>()

    var state: AccountState by mutableStateOf(AccountState.Loading)
        private set
    var busy by mutableStateOf(false)
        private set
    var error: String? by mutableStateOf(null)
        private set
    var notice: String? by mutableStateOf(null)
        private set
    var phones: List<Phone> by mutableStateOf(emptyList())
        private set
    var events: List<HouseEvent> by mutableStateOf(emptyList())
        private set
    var pairingCode: PairingCode? by mutableStateOf(null)
        private set

    init {
        refresh()
    }

    fun clearMessages() {
        error = null
        notice = null
    }

    fun signIn(email: String, password: String) {
        emailProblem(email)?.let { error = it; return }
        if (password.isEmpty()) { error = "Enter your password."; return }
        run {
            backend.auth.signInWithEmailAndPassword(email.trim(), password).await()
            refresh()
        }
    }

    fun signUp(email: String, password: String) {
        (emailProblem(email) ?: newPasswordProblem(password))?.let { error = it; return }
        run(signingUp = true) {
            val user = backend.auth.createUserWithEmailAndPassword(email.trim(), password).await().user!!
            refresh()
            user.sendEmailVerification().await()
        }
    }

    fun resetPassword(email: String) {
        emailProblem(email)?.let { error = it; return }
        run {
            try {
                backend.auth.sendPasswordResetEmail(email.trim()).await()
            } catch (e: FirebaseAuthException) {
                if (e.errorCode != "ERROR_USER_NOT_FOUND") throw e
            }
            notice = RESET_SENT
        }
    }

    fun resendVerification() = run {
        backend.auth.currentUser!!.sendEmailVerification().await()
        notice = "Sent. Check your inbox."
    }

    fun checkVerification() = run {
        val user = backend.auth.currentUser!!
        user.reload().await()
        if (backend.auth.currentUser?.isEmailVerified == true) {
            user.getIdToken(true).await() // The server reads "verified" from a fresh token.
            refresh()
        } else {
            error = "Not verified yet. Open the link in the email we sent."
        }
    }

    fun createHousehold(name: String) {
        householdNameProblem(name)?.let { error = it; return }
        run {
            // The listener on the user record moves the screen on.
            backend.functions.getHttpsCallable("createHousehold").call(mapOf("name" to name.trim())).await()
        }
    }

    fun newPairingCode() {
        pairingCode = null
        run {
            val asked = SystemClock.elapsedRealtime()
            val reply = backend.functions.getHttpsCallable("createPairingCode").call().await().getData() as Map<*, *>
            pairingCode = PairingCode(
                secret = reply["secret"] as String,
                code = reply["code"] as String,
                expiresAtElapsedMs = asked + (reply["expiresInSeconds"] as Number).toLong() * 1000,
            )
        }
    }

    fun forgetPairingCode() {
        pairingCode = null
    }

    fun renamePhone(phone: Phone, name: String) {
        val home = state as? AccountState.Home ?: return
        // Not awaited: the change shows at once and is sent when there is a connection.
        backend.db.document("households/${home.householdId}/devices/${phone.id}").update("name", name)
            .addOnFailureListener { error = Failure.Other.message() }
    }

    fun setSensitivity(phone: Phone, value: Sensitivity) = change("devices/${phone.id}", "sensitivity", value.wireName)

    /** [on] true means alerts for this camera are wanted again. Recording is not affected. */
    fun setAlerts(phone: Phone, on: Boolean) = change("devices/${phone.id}", "alertsOff", !on)

    /** Pauses this camera's movement alerts for five minutes. Copying carries on. */
    fun moving(phone: Phone) =
        change("devices/${phone.id}", "movingUntil", Timestamp(Date(System.currentTimeMillis() + 5 * 60_000)))

    fun markNotAPerson(eventId: String) = change("events/$eventId", "notAPerson", true)

    private fun change(path: String, field: String, value: Any) {
        val home = state as? AccountState.Home ?: return
        // Not awaited: the change shows at once and is sent when there is a connection.
        backend.db.document("households/${home.householdId}/$path").update(field, value)
            .addOnFailureListener { error = Failure.Other.message() }
    }

    fun removePhone(phone: Phone) = run {
        backend.functions.getHttpsCallable("removeDevice").call(mapOf("deviceId" to phone.id)).await()
    }

    fun deleteHousehold(typedName: String, password: String) {
        val home = state as? AccountState.Home ?: return
        if (typedName != home.name) { error = "Type the household name exactly."; return }
        run {
            val user = backend.auth.currentUser!!
            user.reauthenticate(EmailAuthProvider.getCredential(user.email!!, password)).await()
            user.getIdToken(true).await()
            stopListening() // Don't watch records while the server removes them.
            try {
                backend.functions.getHttpsCallable("deleteHousehold").call(mapOf("name" to typedName)).await()
                backend.clearSavedData()
                HouseStore(getApplication()).clear()
            } finally {
                refresh() // Shows setup again, or the household if deleting failed.
            }
        }
    }

    fun signOut() = run {
        stopListening()
        stopAlerts(backend)
        state = AccountState.Loading // The old household leaves the screen first.
        backend.auth.signOut()
        backend.clearSavedData()
        clearDownloads(getApplication())
        HouseStore(getApplication()).clear()
        state = AccountState.SignedOut
    }

    private fun refresh() {
        stopListening()
        val user = backend.auth.currentUser
        when {
            user == null || isDeviceUser(user.uid) -> state = AccountState.SignedOut
            !user.isEmailVerified -> state = AccountState.Unverified(user.email.orEmpty())
            else -> watchUser(user.uid)
        }
    }

    private fun watchUser(uid: String) {
        state = AccountState.Loading
        var watched: String? = null
        var household: ListenerRegistration? = null
        listeners += backend.db.document("users/$uid")
            .addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, failure ->
                if (failure != null || snapshot == null) {
                    error = Failure.Other.message()
                    return@addSnapshotListener
                }
                val id = snapshot.getString("householdId")
                if (id == null) {
                    household?.remove()
                    watched = null
                    // An empty answer from the phone's own cache doesn't prove there's no household.
                    if (!snapshot.metadata.isFromCache) state = AccountState.NeedsHousehold
                } else if (id != watched) {
                    household?.remove()
                    watched = id
                    household = watchHousehold(id).also { listeners += it }
                    listeners += watchPhones(id)
                    listeners += watchEvents(id)
                    registerForAlerts(backend)
                }
            }
    }

    private fun watchHousehold(id: String) = backend.db.document("households/$id")
        .addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, _ ->
            val name = snapshot?.getString("name") ?: return@addSnapshotListener
            state = AccountState.Home(id, name, offline = snapshot.metadata.isFromCache)
        }

    private fun watchPhones(id: String) = backend.db.collection("households/$id/devices")
        .whereEqualTo("active", true)
        .addSnapshotListener { snapshot, _ ->
            phones = snapshot?.documents.orEmpty().map {
                Phone(
                    id = it.id,
                    name = it.getString("name").orEmpty(),
                    role = it.getString("role").orEmpty(),
                    status = it.getString("status"),
                    lastSeenMs = it.getTimestamp("lastSeenAt", ESTIMATE)?.toDate()?.time,
                    health = healthReport(it.get("health") as? Map<*, *>),
                    sensitivity = Sensitivity.of(it.getString("sensitivity")),
                    alertsOff = it.getBoolean("alertsOff") == true,
                    movingUntilMs = it.getTimestamp("movingUntil")?.toDate()?.time ?: 0,
                )
            }.sortedBy { it.name }
        }

    private fun healthReport(map: Map<*, *>?) = map?.let {
        HealthReport(
            batteryPercent = (it["batteryPercent"] as? Number)?.toInt(),
            charging = it["charging"] as? Boolean,
            temperature = (it["batteryTemperature"] as? Number)?.toDouble(),
            freeStorageGb = (it["freeStorageGb"] as? Number)?.toDouble(),
            recording = it["recording"] == true,
            state = HealthState.of(it["healthState"] as? String),
            stoppedForHeat = it["stoppedForHeat"] == true,
            detectionPaused = it["detection"] == "paused",
            detecting = it["detection"] == "on",
            protected = it["protected"] as? Boolean,
            horizontalFov = (it["horizontalFov"] as? Number)?.toDouble(),
            verticalFov = (it["verticalFov"] as? Number)?.toDouble(),
        )
    }

    private fun watchEvents(id: String) = backend.db.collection("households/$id/events")
        .orderBy("startedAt", Query.Direction.DESCENDING)
        .limit(20)
        .addSnapshotListener { snapshot, _ ->
            events = snapshot?.documents.orEmpty().map {
                HouseEvent(
                    deviceId = it.getString("deviceId").orEmpty(),
                    type = it.getString("type").orEmpty(),
                    startedAtMs = it.getTimestamp("startedAt")?.toDate()?.time ?: 0,
                    endedAtMs = it.getTimestamp("endedAt")?.toDate()?.time,
                    batteryPercent = it.getLong("batteryPercent")?.toInt(),
                    id = it.id,
                    notAPerson = it.getBoolean("notAPerson") == true,
                    reason = it.getString("reason"),
                )
            }
        }

    private fun stopListening() {
        listeners.forEach { it.remove() }
        listeners.clear()
        phones = emptyList()
        events = emptyList()
        pairingCode = null
    }

    /** Runs one request at a time and turns failures into messages. */
    private fun run(signingUp: Boolean = false, work: suspend () -> Unit) {
        if (busy) return
        busy = true
        clearMessages()
        viewModelScope.launch {
            try {
                work()
            } catch (e: FirebaseNetworkException) {
                error = Failure.NoInternet.message()
            } catch (e: FirebaseAuthException) {
                error = authFailure(e.errorCode, signingUp).message()
            } catch (e: FirebaseFunctionsException) {
                val offline = e.code == FirebaseFunctionsException.Code.UNAVAILABLE ||
                    generateSequence<Throwable>(e) { it.cause }.any { it is java.io.IOException }
                error = if (offline) Failure.NoInternet.message() else e.message ?: Failure.Other.message()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AccountViewModel", "Unexpected failure", e)
                // Some libraries report a lost connection as a general "internal error".
                error = (if (hasNetwork()) Failure.Other else Failure.NoInternet).message()
            } finally {
                busy = false
            }
        }
    }

    private fun hasNetwork() =
        getApplication<Application>().getSystemService(ConnectivityManager::class.java).activeNetwork != null

    override fun onCleared() = stopListening()
}
