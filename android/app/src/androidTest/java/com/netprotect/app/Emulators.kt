package com.netprotect.app

import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.storage.FirebaseStorage
import org.json.JSONObject
import java.net.URL
import java.util.concurrent.TimeUnit

fun <T> await(task: Task<T>): T = Tasks.await(task, 30, TimeUnit.SECONDS)

/** A second phone, run by the test beside the app, with its own sign-in. */
class OtherPhone(context: Context, name: String) {
    private val app = FirebaseApp.getApps(context).firstOrNull { it.name == name }
        ?: FirebaseApp.initializeApp(context, createBackend(context).auth.app.options, name)
    val auth = FirebaseAuth.getInstance(app).apply { runCatching { useEmulator(BuildConfig.EMULATOR_HOST, 9099) } }
    private val functions = FirebaseFunctions.getInstance(app).apply { useEmulator(BuildConfig.EMULATOR_HOST, 5001) }

    /** The same services the app's own screens would be given. */
    val backend by lazy {
        val database = FirebaseFirestore.getInstance(app).apply { useEmulator(BuildConfig.EMULATOR_HOST, 8085) }
        val storage = FirebaseStorage.getInstance(app).apply { useEmulator(BuildConfig.EMULATOR_HOST, 9199) }
        Backend(auth, functions, storage) { database }
    }

    fun call(function: String, data: Map<String, Any> = emptyMap()): Map<*, *> =
        await(functions.getHttpsCallable(function).call(data)).getData() as Map<*, *>
}

/** Does what a person would do with an emailed link, using the Auth emulator's inbox. */
object Inbox {
    fun link(email: String, kind: String): String {
        val host = BuildConfig.EMULATOR_HOST
        val inbox = URL("http://$host:9099/emulator/v1/projects/demo-netprotect/oobCodes").readText()
        val codes = JSONObject(inbox).getJSONArray("oobCodes")
        val link = (codes.length() - 1 downTo 0).map(codes::getJSONObject)
            .first { it.getString("email") == email && it.getString("requestType") == kind }
            .getString("oobLink")
        return link.replace("127.0.0.1", host).replace("localhost", host)
    }

    fun open(link: String) {
        URL(link).readText()
    }
}
