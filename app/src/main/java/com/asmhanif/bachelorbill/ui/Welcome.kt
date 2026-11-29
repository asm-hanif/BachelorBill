package com.asmhanif.bachelorbill.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.asmhanif.bachelorbill.data.GroupState
import com.asmhanif.bachelorbill.sync.SyncStatus
import com.asmhanif.bachelorbill.ui.theme.PendingAmber
import com.asmhanif.bachelorbill.ui.theme.PendingAmberBg

private enum class WelcomePage { Main, Create, Join }

@Composable
fun WelcomeScreen(
    savedName: String,
    prefillCode: String?,
    canCancel: Boolean,
    onCreate: (groupName: String, myName: String) -> Unit,
    onJoin: (code: String, myName: String) -> Boolean,
    onCancel: () -> Unit,
) {
    val ctx = LocalContext.current
    var page by rememberSaveable(prefillCode) { mutableStateOf(if (prefillCode != null) WelcomePage.Join else WelcomePage.Main) }
    var myName by rememberSaveable { mutableStateOf(savedName) }
    var groupName by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable(prefillCode) { mutableStateOf(prefillCode.orEmpty()) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        AppLogo(80.dp)
        Text(
            "BachelorBill",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            "Mess & House Expense Manager",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        TextInput(myName, { myName = it }, "Your Name")

        when (page) {
            WelcomePage.Main -> {
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = { page = WelcomePage.Create },
                        enabled = myName.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Create a Group")
                    }

                    OutlinedButton(
                        onClick = { page = WelcomePage.Join },
                        enabled = myName.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Join a Group")
                    }
                }
            }

            WelcomePage.Create -> {
                Section("Create a New Group") {
                    TextInput(groupName, { groupName = it }, "Group Name (e.g. Room 4B Mess)")
                    Button(
                        onClick = { onCreate(groupName.trim(), myName.trim()) },
                        enabled = myName.isNotBlank() && groupName.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Create Group (You Become Admin)") }

                    TextButton(
                        onClick = { page = WelcomePage.Main },
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    ) { Text("Back") }
                }
            }

            WelcomePage.Join -> {
                Section("Join an Existing Group") {
                    TextInput(code, { code = it.uppercase(); error = null }, "Join Code (XXXX-XXXX-XXXX-XXXX)")
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                scanQr(
                                    ctx,
                                    onResult = { code = it.substringAfterLast('/').uppercase(); error = null },
                                    onError = { error = it }
                                )
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Scan QR") }
                        Button(
                            onClick = { if (!onJoin(code, myName.trim())) error = "That code is not valid" },
                            enabled = myName.isNotBlank() && code.isNotBlank(),
                            modifier = Modifier.weight(1f),
                        ) { Text("Join") }
                    }

                    TextButton(
                        onClick = { page = WelcomePage.Main },
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    ) { Text("Back") }
                }
            }
        }

        if (canCancel && page == WelcomePage.Main) {
            TextButton(onClick = onCancel) { Text("Back to my groups") }
        }
    }
}

/** Shown after entering a code until the first data arrives from a group device. */
@Composable
fun FinishJoinScreen(
    gs: GroupState,
    status: SyncStatus,
    myName: String,
    onClaim: (String) -> Unit,
    onNew: (String) -> Unit,
    onLeave: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(myName) }
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (!gs.synced) {
            Text("Joining the group…", style = MaterialTheme.typography.headlineSmall)
            CircularProgressIndicator()
            Text(
                "Connecting to group server and nearby devices to fetch group data...",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(syncLabel(status), style = MaterialTheme.typography.labelLarge)
            status.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        } else {
            Text("Welcome to ${gs.name}", style = MaterialTheme.typography.headlineSmall)
            Section("I am already a member") {
                Text("Pick yourself if you reinstalled the app or changed phone.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                gs.members.entries.sortedBy { it.value.name.lowercase() }.forEach { (id, m) ->
                    OutlinedButton(onClick = { onClaim(id) }, modifier = Modifier.fillMaxWidth()) { Text("I am ${m.name}") }
                }
            }
            Section("I am new here") {
                var nameError by remember { mutableStateOf<String?>(null) }
                TextInput(name, { name = it; nameError = null }, "Your name")
                nameError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                Button(
                    onClick = {
                        val trimmed = name.trim()
                        if (gs.members.values.any { it.active && it.name.equals(trimmed, ignoreCase = true) }) {
                            nameError = "A member named '$trimmed' already exists in this group. Names must be unique."
                        } else {
                            onNew(trimmed)
                        }
                    },
                    enabled = name.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Join as new member") }
            }
        }
        TextButton(onClick = onLeave) { Text("Cancel") }
    }
}

@Composable
fun PendingApprovalScreen(
    gs: GroupState,
    status: SyncStatus,
    onLeave: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        AppLogo(80.dp)
        Text("Waiting for Admin Approval", style = MaterialTheme.typography.headlineSmall)
        StatusBadge("Join Request Sent", PendingAmberBg, PendingAmber)
        Text(
            "Your request to join \"${gs.name}\" has been sent to the group admins.\n" +
                "Once an admin approves your request on their device, your app will automatically unlock.",
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        CircularProgressIndicator()
        Text(syncLabel(status), style = MaterialTheme.typography.labelMedium)
        OutlinedButton(onClick = onLeave) { Text("Cancel request / Leave group") }
    }
}

fun syncLabel(s: SyncStatus): String = when {
    !s.running -> "Sync is off"
    s.internet -> "Online (Firebase Cloud Connected)"
    else -> "Connecting to Firebase Cloud..."
}
