package com.netprotect.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // A signed-in owner goes straight back to their home screen.
        val start = if (createBackend(this).auth.currentUser != null) Screen.Viewer else Screen.Start
        setContent { NetProtectApp(start) }
    }
}
