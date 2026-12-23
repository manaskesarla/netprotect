package com.netprotect.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.netprotect.app.pairing.isDeviceUser
import com.netprotect.app.alerts.AlertRequests
import com.netprotect.app.alerts.EXTRA_EVENT
import com.netprotect.app.recording.EXTRA_CONFIRM_STOP
import com.netprotect.app.recording.EXTRA_RESUME
import com.netprotect.app.recording.RecordingRequests
import com.netprotect.app.recording.RecordingState
import com.netprotect.app.recording.RecordingStatus
import com.netprotect.app.recording.RecordingWish

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // A signed-in owner or a paired phone goes straight back to its own screen.
        val user = createBackend(this).auth.currentUser
        val recording = RecordingStatus.current.value.state != RecordingState.Idle || RecordingWish(this).wanted
        val start = when {
            recording || isDeviceUser(user?.uid) -> Screen.Camera
            user == null -> Screen.Start
            else -> Screen.Viewer
        }
        if (savedInstanceState == null) takeRequests(intent)
        setContent { NetProtectApp(start) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeRequests(intent)
    }

    private fun takeRequests(intent: Intent) {
        if (intent.getBooleanExtra(EXTRA_RESUME, false)) RecordingRequests.resume = true
        if (intent.getBooleanExtra(EXTRA_CONFIRM_STOP, false)) RecordingRequests.confirmStop = true
        intent.getStringExtra(EXTRA_EVENT)?.let { AlertRequests.eventId = it }
    }
}
