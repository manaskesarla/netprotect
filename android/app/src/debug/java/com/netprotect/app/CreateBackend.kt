package com.netprotect.app

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.storage.FirebaseStorage

private var backend: Backend? = null

/**
 * Connects to the local emulators. The "demo-" project ID means no real project exists,
 * so nothing here is secret and nothing can reach the cloud.
 */
@Synchronized
fun createBackend(context: Context): Backend = backend ?: run {
    val options = FirebaseOptions.Builder()
        .setProjectId("demo-netprotect")
        .setStorageBucket("demo-netprotect.appspot.com")
        .setApplicationId("1:1234567890:android:0000000000000000")
        // Not a secret. Some libraries reject a key that is not 39 characters starting with "A".
        .setApiKey("A-fake-key-for-local-emulators-00000000")
        .build()
    val app = FirebaseApp.initializeApp(context.applicationContext, options)
    val host = BuildConfig.EMULATOR_HOST
    Backend(
        auth = FirebaseAuth.getInstance(app).apply { useEmulator(host, 9099) },
        functions = FirebaseFunctions.getInstance(app).apply { useEmulator(host, 5001) },
        storage = FirebaseStorage.getInstance(app).apply { useEmulator(host, 9199) },
        openDatabase = { FirebaseFirestore.getInstance(app).apply { useEmulator(host, 8085) } },
    ).also { backend = it }
}
