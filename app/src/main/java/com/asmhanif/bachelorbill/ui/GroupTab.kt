package com.asmhanif.bachelorbill.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import com.asmhanif.bachelorbill.data.Repository
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.asmhanif.bachelorbill.BillApp
import com.asmhanif.bachelorbill.core.Config
import com.asmhanif.bachelorbill.core.JoinCode
import com.asmhanif.bachelorbill.core.Member
import com.asmhanif.bachelorbill.core.ROLE_ADMIN
import com.asmhanif.bachelorbill.core.ROLE_MEMBER
import com.asmhanif.bachelorbill.data.GroupState
import com.asmhanif.bachelorbill.data.PersistedMeta
import com.asmhanif.bachelorbill.sync.SyncStatus
import com.asmhanif.bachelorbill.ui.theme.PendingAmber
import com.asmhanif.bachelorbill.ui.theme.PendingAmberBg
import java.text.DateFormat
import java.util.Date

@Composable
fun GroupTab(app: BillApp, gs: GroupState, meta: PersistedMeta, status: SyncStatus) {
    val repo = app.repo
    val ctx = LocalContext.current
    var memberDialog by remember { mutableStateOf<String?>(null) }
    var leave by remember { mutableStateOf(false) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // ---------------------------------------------------------------- invite
        item {
            Section("Invite members") {
                if (gs.isAdmin) {
                    val code = gs.secret.code
                    Text(code, style = MaterialTheme.typography.headlineSmall, fontFamily = FontFamily.Monospace)
                    Text("Share this code or QR with your roommates. When they join, their request will appear under 'Pending Join Requests' below for your approval.", style = MaterialTheme.typography.bodySmall)
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) { QrCode(JoinCode.toLink(code)) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Join code", code))
                        }) { Text("Copy code") }
                        OutlinedButton(onClick = {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, "Join ${gs.name} on BachelorBill. Code: $code  (${JoinCode.toLink(code)})")
                            }
                            ctx.startActivity(Intent.createChooser(send, "Share code"))
                        }) { Text("Share code") }
                    }
                } else Text("Ask an admin to show you the group's join code or QR.")
            }
        }

        // ---------------------------------------------------------------- join requests
        if (gs.isAdmin && gs.pendingMembers.isNotEmpty()) {
            item {
                Section("Pending Join Requests (${gs.pendingMembers.size})") {
                    Text("These users entered the join code and are waiting for your approval to join.", style = MaterialTheme.typography.bodySmall)
                    gs.pendingMembers.forEach { (id, m) ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(m.name, style = MaterialTheme.typography.titleMedium)
                                StatusBadge("Awaiting approval", PendingAmberBg, PendingAmber)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = { repo.rejectMember(gs.groupId, id) }) {
                                    Text("Reject", color = MaterialTheme.colorScheme.error)
                                }
                                Button(onClick = { repo.approveMember(gs.groupId, id) }) {
                                    Text("Approve")
                                }
                            }
                        }
                    }
                }
            }
        }

        if (gs.isAdmin && gs.rejectedMembers.isNotEmpty()) {
            item {
                Section("Declined requests (${gs.rejectedMembers.size})") {
                    gs.rejectedMembers.forEach { (id, m) ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(m.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                            TextButton(onClick = { repo.approveMember(gs.groupId, id) }) { Text("Approve instead") }
                        }
                    }
                }
            }
        }

        // ---------------------------------------------------------------- members
        item {
            Section("Members (${gs.activeMembers.size} active)") {
                gs.activeMembers.entries.sortedBy { it.value.name.lowercase() }.forEach { (id, m) ->
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = gs.isAdmin) { memberDialog = id },
                        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text(m.name + if (id == gs.myId) " (you)" else "", style = MaterialTheme.typography.titleSmall)
                            val min = m.minMeals
                            Text(
                                if (min != null) "Minimum meals: $min" else "Default minimum",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        when {
                            m.isCreator -> Badge("Primary Admin")
                            m.role == ROLE_ADMIN -> Badge("Co-Admin")
                        }
                    }
                }
                if (gs.isAdmin) Text("Tap a member to make them admin, set their minimum meals, or remove them.", style = MaterialTheme.typography.bodySmall)
            }
        }

        // ---------------------------------------------------------------- group settings
        item { SettingsSection(gs, app) }

        // ---------------------------------------------------------------- sync
        item {
            Section("Cloud Sync") {
                KeyValue("Status", syncLabel(status))
                if (status.lastSync > 0) KeyValue("Last Cloud Update", DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(status.lastSync)))
                status.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                status.groups[gs.groupId]?.let { info ->
                    KeyValue("Records in cloud", info.docs.toString() + if (info.pendingWrites) " (changes waiting to upload)" else "")
                }
                cloudHint(status, gs)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                Text("Group data is end-to-end sealed with your join code and synced through Firebase in real time.", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { app.sync.syncNow() }, modifier = Modifier.fillMaxWidth()) { Text("Retry connection") }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Keep syncing in background")
                        Text("Needed to get join requests and notices while the app is closed.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = meta.background, onCheckedChange = { repo.setBackground(it) })
                }
            }
        }

        // ---------------------------------------------------------------- me
        item {
            var nameError by remember { mutableStateOf<String?>(null) }
            Section("My profile") {
                var name by remember(gs.me?.name) { mutableStateOf(gs.me?.name.orEmpty()) }
                TextInput(name, { name = it; nameError = null }, "My name")
                nameError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                Button(
                    onClick = { nameError = repo.setMyName(gs.groupId, name) },
                    enabled = name.isNotBlank() && name.trim() != gs.me?.name,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Save name") }

                OutlinedButton(
                    onClick = { leave = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (gs.isCreator) "Remove group from this phone" else "Leave this group", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    memberDialog?.let { id ->
        gs.members[id]?.let { m ->
            MemberDialog(
                gs = gs,
                id = id,
                m = m,
                onSave = { repo.setMember(gs.groupId, id, it) },
                onRemove = { repo.removeMember(gs.groupId, id) },
                onDismiss = { memberDialog = null }
            )
        }
    }
    if (leave) ConfirmDialog(
        if (gs.isCreator) "Remove group from this phone?" else "Leave group?",
        if (gs.isCreator) "The group and its data stay available to the other members. You can join again with the code."
        else "You will be switched off in this group and it is removed from your phone. An admin can switch you back on.",
        if (gs.isCreator) "Remove" else "Leave",
        { repo.leaveGroup(gs.groupId) },
        { leave = false },
    )
}

@Composable
private fun SettingsSection(gs: GroupState, app: BillApp) {
    val cfg = gs.config ?: return
    if (!gs.isAdmin) {
        Section("Group rules") {
            KeyValue("Group name", gs.name)
            KeyValue("Default minimum meals", if (cfg.minMeals > 0) "${cfg.minMeals} meals" else "No minimum (0)")
            KeyValue("Breakfast counted", if (cfg.breakfast) "Yes" else "No")
            KeyValue("Rate calculation", if (cfg.rateOnBillable) "Based on billed meals" else "Based on actual meals")
            Text("🔒 Only admins and co-admins can edit group rules.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    var name by remember(cfg) { mutableStateOf(cfg.name) }
    var min by remember(cfg) { mutableStateOf(if (cfg.minMeals > 0) cfg.minMeals.toString() else "") }
    var breakfast by remember(cfg) { mutableStateOf(cfg.breakfast) }
    var onBillable by remember(cfg) { mutableStateOf(cfg.rateOnBillable) }
    Section("Group rules (admin & co-admin)") {
        TextInput(name, { name = it }, "Group name")
        NumberField(min, { min = it }, "Minimum meals for everyone", hint = "Someone who eats fewer still pays for this many. Leave empty for no minimum; override per member in the list above.")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Count breakfast as a meal", modifier = Modifier.weight(1f))
            Switch(breakfast, { breakfast = it })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Per-meal rate uses billed meals")
                Text(
                    if (onBillable) "Rate = market ÷ billed meals (incl. minimums). Total collected equals market cost exactly."
                    else "Rate = market ÷ meals actually eaten. Minimums can collect more than the market cost.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(onBillable, { onBillable = it })
        }
        Button(
            onClick = { app.repo.setConfig(gs.groupId, Config(name.trim(), min.toIntOrNull() ?: 0, breakfast, onBillable)) },
            enabled = name.isNotBlank(), modifier = Modifier.fillMaxWidth(),
        ) { Text("Save rules") }
    }
}

@Composable
private fun MemberDialog(
    gs: GroupState,
    id: String,
    m: Member,
    onSave: (Member) -> Boolean,
    onRemove: () -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf(m.name) }
    var admin by remember { mutableStateOf(m.role == ROLE_ADMIN) }
    var active by remember { mutableStateOf(m.active) }
    var min by remember { mutableStateOf(m.minMeals?.toString() ?: "") }
    var nameError by remember { mutableStateOf<String?>(null) }
    var showRemoveDialog by remember { mutableStateOf(false) }
    val lastAdmin = m.isCreator || (m.role == ROLE_ADMIN && gs.activeMembers.values.count { it.role == ROLE_ADMIN } <= 1)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Member Details") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextInput(name, { name = it; nameError = null }, "Member Name")
                nameError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Admin"); Switch(admin, { admin = it }, enabled = !lastAdmin)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Active member"); Switch(active, { active = it }, enabled = !lastAdmin)
                }
                NumberField(min, { min = it }, "Minimum meals for this member", hint = "Empty = group default, 0 = no minimum")
                if (lastAdmin) Text(if (m.isCreator) "The Primary Admin always stays an active admin." else "This is the only admin. Make someone else admin first.", style = MaterialTheme.typography.bodySmall)

                if (!lastAdmin) {
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    OutlinedButton(
                        onClick = { showRemoveDialog = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Remove member from group", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = {
                    val trimmed = name.trim()
                    if (!active) {
                        onRemove()
                        onDismiss()
                    } else {
                        val saved = onSave(m.copy(name = trimmed, role = if (admin) ROLE_ADMIN else ROLE_MEMBER, active = active, minMeals = min.toIntOrNull()))
                        if (saved) onDismiss() else nameError = "A member named '$trimmed' already exists in this group."
                    }
                }
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )

    if (showRemoveDialog) {
        AlertDialog(
            onDismissRequest = { showRemoveDialog = false },
            title = { Text("Remove ${m.name}?") },
            text = {
                Text("This member and all their meal and deposit records will be automatically erased from the group and bills.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRemove()
                        showRemoveDialog = false
                        onDismiss()
                    }
                ) {
                    Text("Remove Member", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRemoveDialog = false }) { Text("Cancel") }
            }
        )
    }
}
