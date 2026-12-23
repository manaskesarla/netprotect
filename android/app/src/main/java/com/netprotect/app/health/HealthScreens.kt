package com.netprotect.app.health

import android.content.Context
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign

/** Remembers that the user has checked this phone is safe to leave running. */
class SafetyCheck(context: Context) {
    private val preferences = context.getSharedPreferences("safety", Context.MODE_PRIVATE)

    var done: Boolean
        get() = preferences.getBoolean("checked", false)
        set(value) = preferences.edit().putBoolean("checked", value).apply()
}

/** Shown once, before the phone is first used as a camera. The app can't see a damaged battery. */
@Composable
fun SafetyCheckScreen(onChecked: () -> Unit, onLeave: () -> Unit) {
    Text("Check this phone first", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
    Text(
        "• Don't use a phone that is swollen, leaking, bent or unusually hot.\n" +
            "• Use an undamaged charger that suits this phone.\n" +
            "• Keep it on a hard surface with open air around it.\n" +
            "• Keep it away from sunlight, bedding, curtains and paper.",
    )
    Text("NetProtect can't detect every damaged battery.", textAlign = TextAlign.Center)
    Button(onChecked, Modifier.fillMaxWidth()) { Text("I've checked this phone") }
    TextButton(onLeave) { Text("Back") }
}

/** This phone's temperature and battery, with a warning when it is getting hot. */
@Composable
fun PhoneCondition() {
    val condition by PhoneHealth.current.collectAsState()
    val reading = condition.reading ?: return
    val warning = when (condition.state) {
        HealthState.Warm -> "Warm: video quality may drop soon."
        HealthState.Hot -> "Hot: recording at lower quality."
        HealthState.TooHot -> "Too hot. Let this phone cool down."
        else -> null
    }
    warning?.let { Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center) }
    val temperature = reading.temperature?.let { "%.1f °C".format(it) } ?: "Temperature unknown"
    val battery = reading.batteryPercent?.let { "$it%" } ?: "unknown"
    Text("$temperature · Battery $battery, ${if (reading.charging) "charging" else "not charging"}")
}
