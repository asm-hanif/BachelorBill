package com.asmhanif.bachelorbill.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.asmhanif.bachelorbill.core.Notice
import com.asmhanif.bachelorbill.data.GroupState
import com.asmhanif.bachelorbill.data.Repository
import java.text.DateFormat
import java.util.Date

@Composable
fun NoticesTab(gs: GroupState, repo: Repository) {
    val list = remember(gs) { gs.notices.entries.sortedByDescending { it.value.at } }
    var composing by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<String?>(null) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Notice board", style = MaterialTheme.typography.titleLarge)
                if (gs.isAdmin) AddButton("New notice", { composing = true })
            }
        }
        if (!gs.isAdmin) item { Text("Only admins can post notices. Everyone gets a notification.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (list.isEmpty()) item { Empty("No notices yet.") }
        items(list, key = { it.key }) { (id, n) ->
            Section(null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                    Text(n.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    if (gs.isAdmin) IconButton(onClick = { deleting = id }) { Icon(Icons.Default.Delete, "Delete notice") }
                }
                if (n.body.isNotBlank()) Text(n.body)
                Text(
                    "${gs.nameOf(n.author)} · ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(n.at))}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (composing) {
        var title by remember { mutableStateOf("") }
        var body by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { composing = false },
            title = { Text("New notice") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextInput(title, { title = it }, "Title")
                    TextInput(body, { body = it }, "Message", singleLine = false)
                    Text("Every member of the group will get a notification.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(enabled = title.isNotBlank(), onClick = {
                    repo.postNotice(gs.groupId, Repository.newId(), Notice(title.trim(), body.trim(), System.currentTimeMillis(), gs.myId.orEmpty()))
                    composing = false
                }) { Text("Post") }
            },
            dismissButton = { TextButton(onClick = { composing = false }) { Text("Cancel") } },
        )
    }
    deleting?.let { id ->
        ConfirmDialog("Delete notice?", "It will disappear for everyone in the group.", "Delete", { repo.deleteNotice(gs.groupId, id) }, { deleting = null })
    }
}
