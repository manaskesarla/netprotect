package com.netprotect.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.netprotect.app.pairing.isDeviceUser

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // A signed-in owner or a paired phone goes straight back to its own screen.
        val user = createBackend(this).auth.currentUser
        val start = when {
            user == null -> Screen.Start
            isDeviceUser(user.uid) -> Screen.Camera
            else -> Screen.Viewer
        }
        setContent { NetProtectApp(start) }
    }
}
