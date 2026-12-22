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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

data class Phone(val id: String, val name: String, val role: String, val status: String?, val lastSeenMs: Long?)

/** The owner's list of paired phones. */
@Composable
fun PhoneList(phones: List<Phone>, onRename: (Phone, String) -> Unit, onRemove: (Phone) -> Unit) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(phones) {
        while (true) {
            now = System.currentTimeMillis()
            delay(10_000)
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
                Text("$job · ${shownStatus(phone.status, phone.lastSeenMs, now)}")
                phone.lastSeenMs?.let {
                    Text("Last seen ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it))}")
                }
                Row {
                    TextButton({ renaming = phone }) { Text("Rename") }
                    TextButton({ removing = phone }) { Text("Remove") }
                }
            }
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
