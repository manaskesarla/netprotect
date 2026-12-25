package com.netprotect.app.account

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Switch
import androidx.compose.ui.platform.LocalContext
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.netprotect.app.alerts.AlertRequests
import com.netprotect.app.alerts.AlertSettings
import java.text.DateFormat
import java.util.Date
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.netprotect.app.pairing.AddPhone
import com.netprotect.app.pairing.PhoneList

/** Everything a viewer sees: sign-in, verification, household setup and the home screen. */
@Composable
fun AccountScreens(
    onLeave: () -> Unit,
    onShowHouse: () -> Unit,
    onWatch: () -> Unit,
    onTimeline: () -> Unit,
    onFootage: () -> Unit,
    onImpact: () -> Unit,
    account: AccountViewModel = viewModel(),
) {
    val scroll = rememberScrollState()
    val focus = LocalFocusManager.current
    // Messages sit at the top with the keyboard closed, so they can't be hidden behind it.
    LaunchedEffect(account.error, account.notice) {
        if (account.error != null || account.notice != null) {
            focus.clearFocus()
            scroll.animateScrollTo(0)
        }
    }

    Column(
        Modifier.fillMaxWidth().verticalScroll(scroll),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        account.error?.let { Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center) }
        account.notice?.let { Text(it, textAlign = TextAlign.Center) }
        when (val state = account.state) {
            AccountState.Loading -> CircularProgressIndicator()
            AccountState.SignedOut -> SignIn(account, onLeave)
            is AccountState.Unverified -> Verify(account, state.email)
            AccountState.NeedsHousehold -> CreateHousehold(account)
            is AccountState.Home -> Home(account, state, onShowHouse, onWatch, onTimeline, onFootage, onImpact)
        }
    }
}

@Composable
private fun Title(text: String) = Text(text, style = MaterialTheme.typography.headlineMedium)

@Composable
private fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    type: KeyboardType = KeyboardType.Text,
    hidden: Boolean = false,
) = OutlinedTextField(
    value = value,
    onValueChange = onChange,
    label = { Text(label) },
    singleLine = true,
    keyboardOptions = KeyboardOptions(keyboardType = type),
    visualTransformation = if (hidden) PasswordVisualTransformation() else VisualTransformation.None,
    modifier = Modifier.fillMaxWidth(),
)

@Composable
private fun PasswordField(label: String, value: String, onChange: (String) -> Unit) {
    var shown by remember { mutableStateOf(false) }
    Field(label, value, onChange, KeyboardType.Password, hidden = !shown)
    TextButton({ shown = !shown }) { Text(if (shown) "Hide password" else "Show password") }
}

@Composable
private fun SignIn(account: AccountViewModel, onLeave: () -> Unit) {
    var creating by rememberSaveable { mutableStateOf(false) }
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") } // Never saved with the screen state.

    Title(if (creating) "Create an account" else "Sign in")
    Field("Email", email, { email = it }, KeyboardType.Email)
    PasswordField("Password", password) { password = it }
    Button(
        { if (creating) account.signUp(email, password) else account.signIn(email, password) },
        Modifier.fillMaxWidth(),
        enabled = !account.busy,
    ) { Text(if (creating) "Sign up" else "Sign in") }
    OutlinedButton({ creating = !creating; account.clearMessages() }, Modifier.fillMaxWidth(), enabled = !account.busy) {
        Text(if (creating) "I already have an account" else "Create an account")
    }
    if (!creating) {
        TextButton({ account.resetPassword(email) }, enabled = !account.busy) { Text("Forgot password") }
    }
    TextButton(onLeave) { Text("Back") }
}

@Composable
private fun Verify(account: AccountViewModel, email: String) {
    Title("Check your email")
    Text("Open the link we sent to $email, then come back.", textAlign = TextAlign.Center)
    Button({ account.checkVerification() }, Modifier.fillMaxWidth(), enabled = !account.busy) { Text("I've verified") }
    OutlinedButton({ account.resendVerification() }, Modifier.fillMaxWidth(), enabled = !account.busy) { Text("Resend") }
    TextButton({ account.signOut() }, enabled = !account.busy) { Text("Sign out") }
}

@Composable
private fun CreateHousehold(account: AccountViewModel) {
    var name by rememberSaveable { mutableStateOf("") }
    Title("Name your household")
    Field("Name, such as Home", name, { name = it })
    Button({ account.createHousehold(name) }, Modifier.fillMaxWidth(), enabled = !account.busy) { Text("Create") }
    TextButton({ account.signOut() }, enabled = !account.busy) { Text("Sign out") }
}

private enum class HomePage { Cameras, AddPhone, Settings, Delete }

@Composable
private fun Home(
    account: AccountViewModel,
    state: AccountState.Home,
    onShowHouse: () -> Unit,
    onWatch: () -> Unit,
    onTimeline: () -> Unit,
    onFootage: () -> Unit,
    onImpact: () -> Unit,
) {
    var page by rememberSaveable { mutableStateOf(HomePage.Cameras) }
    var confirmingSignOut by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = page != HomePage.Cameras) { page = HomePage.Cameras; account.clearMessages() }

    Title(state.name)
    if (state.offline) Text("Offline", color = MaterialTheme.colorScheme.error)

    when (page) {
        HomePage.Cameras -> {
            Text("My cameras", style = MaterialTheme.typography.titleLarge)
            Button(onWatch, Modifier.fillMaxWidth()) { Text("Watch live") }
            Button(onTimeline, Modifier.fillMaxWidth()) { Text("Timeline and clips") }
            OutlinedButton(onFootage, Modifier.fillMaxWidth()) { Text("Older footage") }
            OutlinedButton(onImpact, Modifier.fillMaxWidth()) { Text("Impact") }
            PhoneList(
                account.phones,
                account.events,
                account::renamePhone,
                account::removePhone,
                account::setSensitivity,
                // The button says what it will do: an "off" camera is turned on.
                { phone, off -> account.setAlerts(phone, on = off) },
                account::markNotAPerson,
                account::moving,
            )
            Button({ page = HomePage.AddPhone }, Modifier.fillMaxWidth()) { Text("Add phone") }
            OutlinedButton(onShowHouse, Modifier.fillMaxWidth()) { Text("House plan") }
            TextButton({ page = HomePage.Settings }) { Text("Settings") }
        }
        HomePage.AddPhone -> AddPhone(account.pairingCode, account.busy, account::newPairingCode) {
            account.forgetPairingCode()
            account.clearMessages()
            page = HomePage.Cameras
        }
        HomePage.Settings -> {
            AlertPreferences()
            Button({ confirmingSignOut = true }, Modifier.fillMaxWidth(), enabled = !account.busy) { Text("Sign out") }
            OutlinedButton({ page = HomePage.Delete }, Modifier.fillMaxWidth()) { Text("Delete household") }
            TextButton({ page = HomePage.Cameras }) { Text("Back") }
        }
        HomePage.Delete -> DeleteHousehold(account, state.name) { page = HomePage.Settings; account.clearMessages() }
    }

    TappedAlert(account, onWatch)

    if (confirmingSignOut) {
        AlertDialog(
            onDismissRequest = { confirmingSignOut = false },
            title = { Text("Sign out?") },
            text = { Text("Household information saved on this phone will be removed.") },
            confirmButton = { TextButton({ confirmingSignOut = false; account.signOut() }) { Text("Yes, sign out") } },
            dismissButton = { TextButton({ confirmingSignOut = false }) { Text("Cancel") } },
        )
    }
}

/** What a tapped notification was about. */
@Composable
private fun TappedAlert(account: AccountViewModel, onWatch: () -> Unit) {
    val event = account.events.firstOrNull { it.id == AlertRequests.eventId } ?: return
    val camera = account.phones.firstOrNull { it.id == event.deviceId }?.name ?: "a removed phone"
    val time = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(event.startedAtMs))
    AlertDialog(
        onDismissRequest = { AlertRequests.eventId = null },
        title = {
            Text(
                when (event.type) {
                    "person" -> "Person seen in $camera"
                    "knock" -> "Knock on $camera"
                    "opened" -> "$camera opened or moved"
                    "forced_entry" -> "Strong impact on $camera"
                    else -> if (event.reason != null) "$camera was moved or disconnected" else "$camera sensor moved"
                },
            )
        },
        text = { Text(time) },
        confirmButton = { TextButton({ AlertRequests.eventId = null; onWatch() }) { Text("Watch live") } },
        dismissButton = {
            if (event.type == "person") {
                TextButton({ account.markNotAPerson(event.id); AlertRequests.eventId = null }) { Text("Not a person") }
            } else {
                TextButton({ AlertRequests.eventId = null }) { Text("Close") }
            }
        },
    )
}

@Composable
private fun AlertPreferences() {
    val context = LocalContext.current
    val settings = remember { AlertSettings(context) }
    var hidden by remember { mutableStateOf(settings.hideRoomName) }
    if (Build.VERSION.SDK_INT >= 33) {
        var allowed by remember {
            mutableStateOf(context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
        }
        val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
        if (!allowed) {
            Button({ ask.launch(Manifest.permission.POST_NOTIFICATIONS) }, Modifier.fillMaxWidth()) {
                Text("Allow notifications")
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Switch(hidden, { hidden = it; settings.hideRoomName = it })
        Text("  Hide the room name on the lock screen")
    }
}

@Composable
private fun DeleteHousehold(account: AccountViewModel, name: String, onCancel: () -> Unit) {
    var typed by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    Text(
        "This permanently deletes \"$name\": its paired phones, events, clips, house plan and members. " +
            "It can't be undone. Your sign-in account stays.",
    )
    PasswordField("Your password", password) { password = it }
    Field("Type $name to confirm", typed, { typed = it })
    Button(
        { account.deleteHousehold(typed, password) },
        Modifier.fillMaxWidth(),
        enabled = !account.busy && typed == name && password.isNotEmpty(),
    ) { Text("Delete forever") }
    TextButton(onCancel, enabled = !account.busy) { Text("Cancel") }
}
