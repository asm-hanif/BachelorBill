package com.asmhanif.bachelorbill.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmhanif.bachelorbill.BillApp
import com.asmhanif.bachelorbill.auth.AuthManager
import com.asmhanif.bachelorbill.core.JoinCode
import com.asmhanif.bachelorbill.data.PersistedMeta
import com.asmhanif.bachelorbill.data.Repository
import com.asmhanif.bachelorbill.data.currentMonth
import com.asmhanif.bachelorbill.sync.SyncStatus

@Composable
fun AppRoot(app: BillApp, link: String?, onLinkHandled: () -> Unit) {
    val repo = app.repo
    val meta by repo.meta.collectAsStateWithLifecycle()
    val ready by repo.ready.collectAsStateWithLifecycle()
    val states by repo.states.collectAsStateWithLifecycle()
    val status by app.sync.status.collectAsStateWithLifecycle()

    val user by AuthManager.userFlow.collectAsStateWithLifecycle(initialValue = AuthManager.currentUser)
    var adding by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(link) { if (link != null) adding = true }

    val uid = user?.uid
    if (uid == null) {
        AuthScreen(onAuthSuccess = { })
        return
    }
    // Load the signed-in account's own data (every account keeps its own copy; nothing is deleted).
    LaunchedEffect(uid) { repo.adoptUser(uid) }

    val prefill = link?.let { l -> JoinCode.parse(l)?.let { JoinCode.format(it) } }
    val active = meta.active?.let { states[it] }
    val savedName = AuthManager.getDisplayName()

    val grp = active
    when (rootScreen(ready, meta.ownerUid == uid, meta, adding, active)) {
        RootScreen.Splash -> Splash()
        RootScreen.Welcome -> WelcomeScreen(
            savedName = savedName,
            prefillCode = prefill,
            canCancel = meta.groups.isNotEmpty(),
            onCreate = { g, n -> repo.createGroup(g, n); adding = false; onLinkHandled() },
            onJoin = { code, n -> repo.joinGroup(code, n).also { ok -> if (ok) { adding = false; onLinkHandled() } } },
            onCancel = { adding = false; onLinkHandled() },
            onLogOut = { AuthManager.signOutSafely() },
        )
        RootScreen.FinishJoin -> FinishJoinScreen(
            gs = grp!!, status = status,
            myName = meta.groups.firstOrNull { Repository.groupIdOf(it) == grp.groupId }?.joinName?.ifBlank { null } ?: savedName,
            onRequest = { repo.requestToJoin(grp.groupId, it) },
            onLeave = { repo.leaveGroup(grp.groupId) },
            onLogOut = { AuthManager.signOutSafely() },
        )
        RootScreen.WaitingForGroup -> PendingApprovalScreen(
            gs = grp!!, status = status,
            requestSent = meta.groups.firstOrNull { Repository.groupIdOf(it) == grp.groupId }?.memberId != null,
            otherGroups = otherGroups(meta, states, grp.groupId),
            onOpenGroup = { repo.setActive(it) },
            onAddGroup = { adding = true },
            onLeave = { repo.leaveGroup(grp.groupId) },
            onLogOut = { AuthManager.signOutSafely() },
        )
        RootScreen.Rejected -> BlockedScreen(
            title = "Join request declined",
            text = "An admin of \"${grp!!.name}\" declined your request. Ask them to reconsider it, or remove the group from your phone.",
            onLeave = { repo.leaveGroup(grp.groupId) },
            otherGroups = otherGroups(meta, states, grp.groupId),
            onOpenGroup = { repo.setActive(it) },
            onLogOut = { AuthManager.signOutSafely() },
        )
        RootScreen.Deactivated -> BlockedScreen(
            title = "You are no longer active",
            text = "An admin switched you off in \"${grp!!.name}\". Ask an admin to switch you back on, or remove the group from your phone.",
            onLeave = { repo.leaveGroup(grp.groupId) },
            otherGroups = otherGroups(meta, states, grp.groupId),
            onOpenGroup = { repo.setActive(it) },
            onLogOut = { AuthManager.signOutSafely() },
        )
        RootScreen.PendingApproval -> PendingApprovalScreen(
            gs = grp!!,
            status = status,
            requestSent = true,
            otherGroups = otherGroups(meta, states, grp.groupId),
            onOpenGroup = { repo.setActive(it) },
            onAddGroup = { adding = true },
            onLeave = { repo.leaveGroup(grp.groupId) },
            onLogOut = { AuthManager.signOutSafely() },
        )
        RootScreen.Main -> MainScaffold(
            app = app, gs = grp!!, meta = meta, status = status,
            groupNames = meta.groups.associate { Repository.groupIdOf(it) to (states[Repository.groupIdOf(it)]?.name ?: it.name.ifBlank { "Group" }) },
            onAddGroup = { adding = true },
            onLogOut = { AuthManager.signOutSafely() }
        )
    }
}

/** The other groups on this phone (id to name), so somebody waiting in one group can still open another. */
private fun otherGroups(meta: PersistedMeta, states: Map<String, com.asmhanif.bachelorbill.data.GroupState>, current: String): List<Pair<String, String>> =
    meta.groups.mapNotNull { g ->
        val id = Repository.groupIdOf(g)
        if (id.isEmpty() || id == current) null
        else id to (states[id]?.name ?: g.name.ifBlank { "Group" })
    }

@Composable
private fun Splash() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

private enum class Tab(val label: String) { Bill("Bill"), Meals("Meals"), Money("Money"), Notices("Notices"), Group("Group") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScaffold(
    app: BillApp,
    gs: com.asmhanif.bachelorbill.data.GroupState,
    meta: PersistedMeta,
    status: SyncStatus,
    groupNames: Map<String, String>,
    onAddGroup: () -> Unit,
    onLogOut: () -> Unit,
) {
    val repo = app.repo
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    var showProfileDialog by remember { mutableStateOf(false) }

    LaunchedEffect(gs.groupId, gs.isAdmin, gs.synced) {
        if (gs.isAdmin && gs.synced) repo.ensureMonth(gs.groupId, currentMonth())
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppLogoIcon(32.dp)
                        Column {
                            Text(gs.name, maxLines = 1, style = MaterialTheme.typography.titleMedium)
                            Text(syncLabel(status), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Menu") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        groupNames.forEach { (id, name) ->
                            DropdownMenuItem(
                                text = { Text(if (id == gs.groupId) "✓ $name" else name) },
                                onClick = { repo.setActive(id); menu = false },
                            )
                        }
                        DropdownMenuItem(text = { Text("My Profile") }, onClick = { menu = false; showProfileDialog = true })
                        DropdownMenuItem(text = { Text("Create / join another group") }, onClick = { menu = false; onAddGroup() })
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("Log Out", color = MaterialTheme.colorScheme.error) },
                            onClick = { menu = false; onLogOut() }
                        )
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { tab = i },
                        icon = {
                            val pending = if (t == Tab.Group && gs.isAdmin) gs.pendingMembers.size else 0
                            BadgedBox(badge = {
                                if (pending > 0) androidx.compose.material3.Badge { Text(pending.toString()) }
                            }) {
                                Icon(
                                    when (t) {
                                        Tab.Bill -> Icons.Default.Home
                                        Tab.Meals -> Icons.AutoMirrored.Filled.List
                                        Tab.Money -> Icons.Default.ShoppingCart
                                        Tab.Notices -> Icons.Default.Notifications
                                        Tab.Group -> Icons.Default.Person
                                    }, t.label
                                )
                            }
                        },
                        label = { Text(t.label) },
                    )
                }
            }
        },
    ) { inner ->
        Column(Modifier.padding(inner).fillMaxSize()) {
            AnimatedContent(targetState = tab, label = "TabTransition") { targetTab ->
                when (Tab.entries[targetTab]) {
                    Tab.Bill -> BillTab(gs)
                    Tab.Meals -> MealsTab(gs, repo)
                    Tab.Money -> MoneyTab(gs, repo)
                    Tab.Notices -> NoticesTab(gs, repo)
                    Tab.Group -> GroupTab(app, gs, meta, status)
                }
            }
        }
    }

    if (showProfileDialog) {
        ProfileDialog(
            gs = gs,
            repo = repo,
            onDismiss = { showProfileDialog = false },
            onLogOut = {
                showProfileDialog = false
                onLogOut()
            }
        )
    }
}

@Composable
private fun ProfileDialog(
    gs: com.asmhanif.bachelorbill.data.GroupState,
    repo: Repository,
    onDismiss: () -> Unit,
    onLogOut: () -> Unit,
) {
    val email = AuthManager.getEmailOrPhone()
    val initialName = AuthManager.getDisplayName()
    var name by remember { mutableStateOf(initialName) }
    var resetStatus by remember { mutableStateOf<String?>(null) }
    var nameError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("My Account Profile") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                KeyValue("Account", email)
                KeyValue("Group Role", if (gs.isAdmin) "Admin / Co-Admin" else "Member")

                TextInput(name, { name = it; nameError = null }, "Display Name")
                nameError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

                OutlinedButton(
                    onClick = {
                        val err = repo.setMyName(gs.groupId, name)
                        nameError = err
                        if (err == null) {
                            AuthManager.updateDisplayName(name, onSuccess = {}, onError = {})
                            resetStatus = "Profile updated successfully!"
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Save Display Name") }

                OutlinedButton(
                    onClick = {
                        AuthManager.forgotPassword(
                            email,
                            onSuccess = { resetStatus = it },
                            onError = { resetStatus = it }
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Reset Password") }

                resetStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }

                HorizontalDivider(Modifier.padding(vertical = 4.dp))

                OutlinedButton(
                    onClick = onLogOut,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Log Out", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}
