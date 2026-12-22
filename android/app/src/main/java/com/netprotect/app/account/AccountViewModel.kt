package com.netprotect.app.account

import android.app.Application
import android.net.ConnectivityManager
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.functions.FirebaseFunctionsException
import com.netprotect.app.createBackend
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
            } finally {
                refresh() // Shows setup again, or the household if deleting failed.
            }
        }
    }

    fun signOut() = run {
        stopListening()
        state = AccountState.Loading // The old household leaves the screen first.
        backend.auth.signOut()
        backend.clearSavedData()
        state = AccountState.SignedOut
    }

    private fun refresh() {
        stopListening()
        val user = backend.auth.currentUser
        when {
            user == null -> state = AccountState.SignedOut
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
                }
            }
    }

    private fun watchHousehold(id: String) = backend.db.document("households/$id")
        .addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, _ ->
            val name = snapshot?.getString("name") ?: return@addSnapshotListener
            state = AccountState.Home(id, name, offline = snapshot.metadata.isFromCache)
        }

    private fun stopListening() {
        listeners.forEach { it.remove() }
        listeners.clear()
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
