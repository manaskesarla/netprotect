package com.netprotect.app.pairing

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.netprotect.app.health.HealthReport
import com.netprotect.app.detect.Sensitivity
import com.netprotect.app.health.HouseEvent
import com.netprotect.app.health.alertLines
import com.netprotect.app.health.details
import com.netprotect.app.health.summary
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

data class Phone(
    val id: String,
    val name: String,
    val role: String,
    val status: String?,
    val lastSeenMs: Long?,
    val health: HealthReport? = null,
    val sensitivity: Sensitivity = Sensitivity.Normal,
    val alertsOff: Boolean = false,
    /** Until when the owner has said this phone is being moved. */
    val movingUntilMs: Long = 0,
)

/** The owner's list of paired phones. */
@Composable
fun PhoneList(
    phones: List<Phone>,
    events: List<HouseEvent>,
    onRename: (Phone, String) -> Unit,
    onRemove: (Phone) -> Unit,
    onSensitivity: (Phone, Sensitivity) -> Unit,
    onAlerts: (Phone, Boolean) -> Unit,
    onNotAPerson: (String) -> Unit,
    onMoving: (Phone) -> Unit,
) {
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val time = { ms: Long -> DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(ms)) }
    val moment = { ms: Long -> DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms)) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(phones) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000) // The moving pause counts down.
        }
    }
    var renaming by remember { mutableStateOf<Phone?>(null) }
    var removing by remember { mutableStateOf<Phone?>(null) }

    if (phones.isEmpty()) Text("No phones added yet.")
    phones.forEach { phone ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text(phone.name, style = MaterialTheme.typography.titleMedium)
                val job = Job.entries.firstOrNull { it.wireName == phone.role }?.label ?: phone.role
                val summary = summary(phone, now, time)
                // The words carry the meaning; the colour only helps them stand out.
                Text(
                    "$job · ${summary.headline}",
                    color = if (summary.problem) MaterialTheme.colorScheme.error else Color.Unspecified,
                )
                if (opened == phone.id) {
                    phone.health?.let { health -> details(health).forEach { Text(it) } }
                    phone.lastSeenMs?.let { Text("Last seen ${moment(it)}") }
                    summary.advice.forEach { Text(it) }
                    if (phone.role == Job.Camera.wireName || phone.role == Job.Vibration.wireName) {
                        Text(if (phone.role == Job.Camera.wireName) "Person detection sensitivity" else "Movement sensitivity")
                        Row {
                            Sensitivity.entries.forEach { option ->
                                TextButton({ onSensitivity(phone, option) }) {
                                    Text(if (phone.sensitivity == option) "✓ ${option.name}" else option.name)
                                }
                            }
                        }
                        TextButton({ onAlerts(phone, phone.alertsOff) }) {
                            Text(if (phone.alertsOff) "Turn alerts on" else "Turn alerts off")
                        }
                    }
                }
                if (phone.role == Job.Camera.wireName) {
                    val left = (phone.movingUntilMs - now) / 1000
                    if (left > 0) {
                        Text("Movement alerts paused for %d:%02d".format(left / 60, left % 60))
                    } else if (opened == phone.id) {
                        TextButton({ onMoving(phone) }) { Text("I'm moving this phone") }
                    }
                }
                Row {
                    TextButton({ opened = if (opened == phone.id) null else phone.id }) {
                        Text(if (opened == phone.id) "Hide details" else "Details")
                    }
                    TextButton({ renaming = phone }) { Text("Rename") }
                    TextButton({ removing = phone }) { Text("Remove") }
                }
            }
        }
    }

    val names = phones.associate { it.id to it.name }
    val alerts = alertLines(events, { names[it] ?: "A removed phone" }, moment)
    if (alerts.isNotEmpty()) {
        Text("Recent alerts", style = MaterialTheme.typography.titleLarge)
        alerts.take(5).forEach { alert ->
            Text(alert.text)
            alert.personEventId?.let { id -> TextButton({ onNotAPerson(id) }) { Text("Not a person") } }
        }
    }

    renaming?.let { phone ->
        var name by remember(phone) { mutableStateOf(phone.name) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Rename phone") },
            text = { OutlinedTextField(name, { name = it.take(40) }, singleLine = true) },
            confirmButton = {
                TextButton({ renaming = null; onRename(phone, name.trim()) }, enabled = name.isNotBlank()) { Text("Save") }
            },
            dismissButton = { TextButton({ renaming = null }) { Text("Cancel") } },
        )
    }
    removing?.let { phone ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove ${phone.name}?") },
            text = {
                Text(
                    "It loses access to the household at once. Recordings saved on that phone stay on it. " +
                        "To use it again you'll need to pair it again.",
                )
            },
            confirmButton = { TextButton({ removing = null; onRemove(phone) }) { Text("Remove phone") } },
            dismissButton = { TextButton({ removing = null }) { Text("Cancel") } },
        )
    }
}
