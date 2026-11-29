package com.asmhanif.bachelorbill.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import com.asmhanif.bachelorbill.core.JoinCode
import com.asmhanif.bachelorbill.data.PersistedMeta
import com.asmhanif.bachelorbill.data.Repository
import com.asmhanif.bachelorbill.data.currentMonth
import com.asmhanif.bachelorbill.sync.Permissions
import com.asmhanif.bachelorbill.sync.SyncStatus

@Composable
fun AppRoot(app: BillApp, link: String?, onLinkHandled: () -> Unit) {
    val ctx = LocalContext.current
    val repo = app.repo
    val meta by repo.meta.collectAsStateWithLifecycle()
    val ready by repo.ready.collectAsStateWithLifecycle()
    val states by repo.states.collectAsStateWithLifecycle()
    val status by app.sync.status.collectAsStateWithLifecycle()

    var adding by rememberSaveable { mutableStateOf(false) }
    var permsOk by remember { mutableStateOf(Permissions.hasSync(ctx)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permsOk = Permissions.hasSync(ctx)
        app.startSync()
    }

    // Ask for Bluetooth/nearby (and notification) permission as soon as there is a group to sync.
    LaunchedEffect(ready, meta.groups.size) {
        if (ready && meta.groups.isNotEmpty()) {
            if (Permissions.hasSync(ctx)) { permsOk = true; app.startSync() } else launcher.launch(Permissions.all())
        }
    }
    LaunchedEffect(link) { if (link != null) adding = true }

    val prefill = link?.let { l -> JoinCode.parse(l)?.let { JoinCode.format(it) } }
    val active = meta.active?.let { states[it] }

    when {
        !ready -> Splash()
        meta.groups.isEmpty() || adding -> WelcomeScreen(
            savedName = meta.myName,
            prefillCode = prefill,
            canCancel = meta.groups.isNotEmpty(),
            onCreate = { g, n -> repo.createGroup(g, n); adding = false; onLinkHandled() },
            onJoin = { code, n -> repo.joinGroup(code, n).also { ok -> if (ok) { adding = false; onLinkHandled() } } },
            onCancel = { adding = false; onLinkHandled() },
        )
        active == null -> Splash()
        active.myId == null -> FinishJoinScreen(
            gs = active, status = status, myName = meta.myName,
            onClaim = { repo.claimMember(active.groupId, it) },
            onNew = { repo.joinAsNew(active.groupId, it) },
            onLeave = { repo.leaveGroup(active.groupId) },
        )
        !active.isApproved -> PendingApprovalScreen(
            gs = active,
            status = status,
            onLeave = { repo.leaveGroup(active.groupId) },
        )
        else -> MainScaffold(
            app = app, gs = active, meta = meta, status = status,
            groupNames = meta.groups.associate { Repository.groupIdOf(it) to (states[Repository.groupIdOf(it)]?.name ?: it.name.ifBlank { "Group" }) },
            permsOk = permsOk,
            requestPerms = { launcher.launch(Permissions.all()) },
            onAddGroup = { adding = true },
        )
    }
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
    permsOk: Boolean,
    requestPerms: () -> Unit,
    onAddGroup: () -> Unit,
) {
    val repo = app.repo
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }

    // Admin devices roll the fixed costs over into each new month automatically.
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
                        DropdownMenuItem(text = { Text("Create / join another group") }, onClick = { menu = false; onAddGroup() })
                        DropdownMenuItem(text = { Text("Sync now") }, onClick = { menu = false; app.sync.syncNow() })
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
                            Icon(
                                when (t) {
                                    Tab.Bill -> Icons.Default.Home
                                    Tab.Meals -> Icons.AutoMirrored.Filled.List
                                    Tab.Money -> Icons.Default.ShoppingCart
                                    Tab.Notices -> Icons.Default.Notifications
                                    Tab.Group -> Icons.Default.Person
                                }, t.label
                            )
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
}
