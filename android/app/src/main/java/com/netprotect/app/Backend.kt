package com.netprotect.app

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.storage.FirebaseStorage
import kotlinx.coroutines.tasks.await

/**
 * The cloud services the app uses. Debug builds connect to the local emulators and release
 * builds to a real project: see `createBackend` in src/debug and src/release.
 */
class Backend(
    val auth: FirebaseAuth,
    val functions: FirebaseFunctions,
    val storage: FirebaseStorage,
    private val openDatabase: () -> FirebaseFirestore,
) {
    var db: FirebaseFirestore = openDatabase()
        private set

    /** Removes everything saved on this phone, then opens an empty database. */
    suspend fun clearSavedData() {
        val old = db
        old.terminate().await()
        old.clearPersistence().await()
        db = openDatabase()
    }
}
