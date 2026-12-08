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
import com.asmhanif.bachelorbill.core.JoinCode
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
    onLogOut: (() -> Unit)? = null,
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
                        Text("Join / Reconnect Existing Group")
                    }

                    Text(
                        "Already an Admin or Member of a group? Tap 'Join / Reconnect Existing Group' and enter your Join Code to reconnect your group and restore your Admin access automatically.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 4.dp)
                    )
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
                                    onResult = { code = JoinCode.parse(it)?.let(JoinCode::format) ?: it.trim().uppercase(); error = null },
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
        if (onLogOut != null && page == WelcomePage.Main) {
            TextButton(onClick = onLogOut) { Text("Log out of account", color = MaterialTheme.colorScheme.error) }
        }
    }
}

/**
 * Shown after entering a code until the group's data has been downloaded; then the person confirms the name
 * for the join request. (People who already belong to the group with this account are reconnected automatically.)
 */
@Composable
fun FinishJoinScreen(
    gs: GroupState,
    status: SyncStatus,
    myName: String,
    onRequest: (String) -> String?,
    onLeave: () -> Unit,
    onLogOut: (() -> Unit)? = null,
) {
    var name by rememberSaveable { mutableStateOf(myName) }
    var error by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Join ${gs.name}", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Your request will be sent to the group admins right away. You get access as soon as one of them approves it, even if you log out in the meantime.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextInput(name, { name = it; error = null }, "Your name")
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        Button(
            onClick = {
                val err = onRequest(name.trim())
                error = err
                sending = err == null
            },
            enabled = name.isNotBlank() && !sending,
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (sending) "Sending…" else "Send join request") }
        Text(syncLabel(status), style = MaterialTheme.typography.labelLarge)
        status.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        TextButton(onClick = onLeave) { Text("Cancel") }
        if (onLogOut != null) TextButton(onClick = onLogOut) { Text("Log out", color = MaterialTheme.colorScheme.error) }
    }
}

/** Shown to somebody whose request was declined, or who was switched off by an admin. */
@Composable
fun BlockedScreen(
    title: String,
    text: String,
    onLeave: () -> Unit,
    otherGroups: List<Pair<String, String>> = emptyList(),
    onOpenGroup: (String) -> Unit = {},
    onLogOut: (() -> Unit)? = null,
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
        Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Text(text, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        otherGroups.forEach { (id, name) -> OutlinedButton(onClick = { onOpenGroup(id) }) { Text("Open $name") } }
        Button(onClick = onLeave) { Text("Remove this group from my phone") }
        if (onLogOut != null) TextButton(onClick = onLogOut) { Text("Log out", color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
fun PendingApprovalScreen(
    gs: GroupState,
    status: SyncStatus,
    requestSent: Boolean = true,
    otherGroups: List<Pair<String, String>> = emptyList(),
    onOpenGroup: (String) -> Unit = {},
    onAddGroup: () -> Unit = {},
    onLeave: () -> Unit,
    onLogOut: (() -> Unit)? = null,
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
        if (requestSent) {
            Text("Waiting for Admin Approval", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            StatusBadge("Join Request Sent", PendingAmberBg, PendingAmber)
            Text(
                (if (gs.synced) "Your request to join \"${gs.name}\" has been sent to the group admins.\n" else "Your join request has been sent to the group admins.\n") +
                    "You do not need to keep the app open: when an admin approves it, the group is yours the next time you open the app. " +
                    "If you are online it unlocks by itself the moment they approve.",
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Text("Opening your group…", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Text(
                "Getting your group's data from the cloud.",
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        CircularProgressIndicator()
        Text(syncLabel(status), style = MaterialTheme.typography.labelMedium)
        if (requestSent) {
            val delivered = status.groups[gs.groupId]?.let { it.fromServer && !it.pendingWrites } == true
            Text(
                if (delivered) "✓ Delivered to the cloud: the admins can see it now." else "Saving your request… it is stored on this phone and is delivered as soon as there is internet.",
                style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center,
            )
        }
        status.error?.let { Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center) }
        cloudHint(status, gs)?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        otherGroups.forEach { (id, name) -> OutlinedButton(onClick = { onOpenGroup(id) }) { Text("Open $name") } }
        OutlinedButton(onClick = onAddGroup) { Text("Create / join another group") }
        OutlinedButton(onClick = onLeave) { Text(if (requestSent) "Cancel request / Leave group" else "Remove this group from my phone") }
        if (onLogOut != null) TextButton(onClick = onLogOut) { Text("Log out", color = MaterialTheme.colorScheme.error) }
    }
}

/** One plain sentence about what the cloud holds for this group (helps find out why a group does not open). */
fun cloudHint(s: SyncStatus, gs: GroupState): String? {
    if (gs.isAdmin) return null
    val info = s.groups[gs.groupId] ?: return null
    return when {
        !info.fromServer -> null
        info.docs == 0 ->
            "The cloud has no data for this join code yet. Check the code, and ask the admin to open the app once with internet so the group is uploaded."
        info.unreadable > 0 && info.unreadable >= info.docs ->
            "The cloud has data for this code but it could not be opened. Check that the code is exactly the one the admin shows."
        else -> null
    }
}

fun syncLabel(s: SyncStatus): String = when {
    !s.running -> "Sync is off"
    s.error != null -> "Sync problem - see Group tab"
    s.internet -> "Online (cloud connected)"
    else -> "Connecting to the cloud…"
}
