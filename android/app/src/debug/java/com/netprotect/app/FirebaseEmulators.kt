package com.netprotect.app

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore

/**
 * Connects to the local emulators. The "demo-" project ID means no real project exists,
 * so nothing here is secret and nothing can reach the cloud.
 *
 * 10.0.2.2 is the computer as seen from an Android emulator. On a real phone,
 * run `adb reverse` for ports 8085 and 9099 and pass "127.0.0.1".
 */
object FirebaseEmulators {
    private const val APP_NAME = "emulators"

    private var connected: Pair<FirebaseAuth, FirebaseFirestore>? = null

    @Synchronized
    fun connect(context: Context, host: String = "10.0.2.2"): Pair<FirebaseAuth, FirebaseFirestore> =
        connected ?: run {
            val options = FirebaseOptions.Builder()
                .setProjectId("demo-netprotect")
                .setApplicationId("1:1234567890:android:0000000000000000")
                .setApiKey("demo-key-for-emulators-only")
                .build()
            val app = FirebaseApp.initializeApp(context.applicationContext, options, APP_NAME)
            val auth = FirebaseAuth.getInstance(app).apply { useEmulator(host, 9099) }
            val db = FirebaseFirestore.getInstance(app).apply { useEmulator(host, 8085) }
            (auth to db).also { connected = it }
        }
}
