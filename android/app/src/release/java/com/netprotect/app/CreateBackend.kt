package com.netprotect.app

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.functions.FirebaseFunctions

private var backend: Backend? = null

/** Needs a real Firebase project's configuration, which does not exist yet. */
@Synchronized
fun createBackend(context: Context): Backend = backend ?: run {
    checkNotNull(FirebaseApp.initializeApp(context.applicationContext)) {
        "No Firebase project is configured. See docs/development.md."
    }
    Backend(FirebaseAuth.getInstance(), FirebaseFunctions.getInstance()) { FirebaseFirestore.getInstance() }
        .also { backend = it }
}
