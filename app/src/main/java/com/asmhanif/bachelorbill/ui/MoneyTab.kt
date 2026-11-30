package com.asmhanif.bachelorbill.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.unit.dp
import com.asmhanif.bachelorbill.core.Deposit
import com.asmhanif.bachelorbill.core.Expense
import com.asmhanif.bachelorbill.core.Fee
import com.asmhanif.bachelorbill.core.Money
import com.asmhanif.bachelorbill.data.GroupState
import com.asmhanif.bachelorbill.data.Repository
import com.asmhanif.bachelorbill.data.currentMonth

private enum class MoneyPage(val label: String) { Market("Market"), Deposits("Deposits"), Fixed("Fixed costs") }

@Composable
fun MoneyTab(gs: GroupState, repo: Repository) {
    var page by rememberSaveable { mutableStateOf(0) }
    var month by rememberSaveable { mutableStateOf(currentMonth()) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MoneyPage.entries.forEachIndexed { i, p -> FilterChip(selected = page == i, onClick = { page = i }, label = { Text(p.label) }) }
        }
        Column(Modifier.padding(horizontal = 12.dp)) { MonthBar(month) { month = it } }
        when (MoneyPage.entries[page]) {
            MoneyPage.Market -> MarketPage(gs, repo, month)
            MoneyPage.Deposits -> DepositsPage(gs, repo, month)
            MoneyPage.Fixed -> FixedPage(gs, repo, month)
        }
    }
}

// ---------------------------------------------------------------------------------- market

@Composable
private fun MarketPage(gs: GroupState, repo: Repository, month: String) {
    val list = remember(gs, month) {
        gs.expenses.entries.filter { it.value.date.startsWith(month) }.sortedByDescending { it.value.date }
    }
    var editing by remember { mutableStateOf<Pair<String?, Expense?>?>(null) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Total ${Money.format(list.sumOf { it.value.amount })}", style = MaterialTheme.typography.titleMedium)
                AddButton("Add market cost", { editing = Pair(null, null) })
            }
        }
        if (list.isEmpty()) item { Empty("No market costs this month.") }
        items(list, key = { it.key }) { (id, e) ->
            val canEdit = gs.isAdmin || e.addedBy == gs.myId
            Section(null, Modifier.clickable(enabled = canEdit) { editing = Pair(id, e) }) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(e.note.ifBlank { "Market" }, style = MaterialTheme.typography.titleMedium)
                    Text(Money.format(e.amount), style = MaterialTheme.typography.titleMedium)
                }
                Text(
                    prettyDate(e.date) + " · " + (e.by?.let { "paid by ${gs.nameOf(it)}" } ?: "common fund") + " · added by ${gs.nameOf(e.addedBy)}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    editing?.let { (id, old) ->
        ExpenseDialog(gs, old, month, onDismiss = { editing = null },
            onSave = { e -> repo.putExpense(gs.groupId, id ?: Repository.newId(), e) },
            onDelete = if (id != null) ({ repo.deleteExpense(gs.groupId, id) }) else null)
    }
}

@Composable
private fun ExpenseDialog(gs: GroupState, old: Expense?, month: String, onDismiss: () -> Unit, onSave: (Expense) -> Unit, onDelete: (() -> Unit)?) {
    var amount by remember { mutableStateOf(old?.let { Money.toInput(it.amount) } ?: "") }
    var note by remember { mutableStateOf(old?.note ?: "") }
    val defaultDate = if (month == currentMonth()) Repository.today() else "$month-01"
    var date by remember { mutableStateOf(old?.date ?: defaultDate) }
    var by by remember { mutableStateOf(old?.by) }
    val members = gs.members.entries.sortedBy { it.value.name.lowercase() }.map { it.key }
    val cents = Money.parse(amount)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (old == null) "Add market cost" else "Edit market cost") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AmountField(amount, { amount = it }, "Amount")
                TextInput(note, { note = it }, "What was bought (optional)")
                DateButton(date, { date = it }, Modifier.fillMaxWidth())
                Picker<String?>("Paid by", by, listOf<String?>(null) + members, { if (it == null) "Common fund" else gs.nameOf(it) }, { by = it })
                Text("Choose a member if they paid from their own pocket: it will be credited back to them.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(enabled = cents != null && cents > 0, onClick = {
                onSave(Expense(date, cents!!, note.trim(), by, old?.addedBy ?: gs.myId.orEmpty())); onDismiss()
            }) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = { onDelete(); onDismiss() }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

// ---------------------------------------------------------------------------------- deposits

@Composable
private fun DepositsPage(gs: GroupState, repo: Repository, month: String) {
    val allDeposits = remember(gs, month) {
        gs.deposits.entries.filter { it.value.date.startsWith(month) }.sortedByDescending { it.value.date }
    }
    val grandTotal = remember(allDeposits) { allDeposits.sumOf { it.value.amount } }

    val activeMembers = remember(gs) {
        gs.members.filterValues { it.active }.entries.sortedBy { it.value.name.lowercase() }
    }

    val memberGroups = remember(allDeposits, activeMembers) {
        val map = HashMap<String, MutableList<Pair<String, Deposit>>>()
        for ((id, d) in allDeposits) {
            map.getOrPut(d.member) { ArrayList() }.add(id to d)
        }
        map.entries.sortedBy { (mid, _) -> gs.nameOf(mid).lowercase() }
    }

    var editing by remember { mutableStateOf<Pair<String?, Deposit?>?>(null) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Grand Total Deposited by All Members", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    Text(Money.format(grandTotal), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
        }

        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Deposits List", style = MaterialTheme.typography.titleMedium)
                if (gs.isAdmin) {
                    AddButton("Add Deposit", { editing = Pair(null, null) })
                }
            }
            if (!gs.isAdmin) {
                Text("🔒 Only admins and co-admins can record deposits.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        if (allDeposits.isEmpty()) {
            item { Empty("No deposits recorded for this month.") }
        } else {
            items(memberGroups, key = { it.key }) { (memberId, depList) ->
                val memberTotal = depList.sumOf { it.second.amount }
                Section(title = null) {
                    Text(gs.nameOf(memberId), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    androidx.compose.material3.HorizontalDivider(Modifier.padding(vertical = 4.dp))

                    depList.forEach { (id, d) ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable(enabled = gs.isAdmin) { editing = Pair(id, d) }
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(prettyDate(d.date), style = MaterialTheme.typography.bodyMedium)
                                if (d.note.isNotBlank()) {
                                    Text(d.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Text(Money.format(d.amount), style = MaterialTheme.typography.titleSmall)
                        }
                    }

                    androidx.compose.material3.HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${gs.nameOf(memberId)}'s Total Deposit", style = MaterialTheme.typography.titleSmall)
                        Text(Money.format(memberTotal), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }

    editing?.let { (id, old) ->
        DepositDialog(
            gs = gs,
            old = old,
            month = month,
            activeMembers = activeMembers,
            onDismiss = { editing = null },
            onSave = { repo.putDeposit(gs.groupId, id ?: Repository.newId(), it) },
            onDelete = if (id != null && gs.isAdmin) ({ repo.deleteDeposit(gs.groupId, id) }) else null
        )
    }
}

@Composable
private fun DepositDialog(
    gs: GroupState,
    old: Deposit?,
    month: String,
    activeMembers: List<Map.Entry<String, com.asmhanif.bachelorbill.core.Member>>,
    onDismiss: () -> Unit,
    onSave: (Deposit) -> Unit,
    onDelete: (() -> Unit)?
) {
    val memberIds = activeMembers.map { it.key }
    var who by remember { mutableStateOf(old?.member ?: memberIds.firstOrNull().orEmpty()) }
    var amount by remember { mutableStateOf(old?.let { Money.toInput(it.amount) } ?: "") }
    var note by remember { mutableStateOf(old?.note ?: "") }
    var date by remember { mutableStateOf(old?.date ?: if (month == currentMonth()) Repository.today() else "$month-01") }
    val cents = Money.parse(amount)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (old == null) "Add Deposit (Admin Only)" else "Edit Deposit") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Picker("Select Member", who, memberIds, { gs.nameOf(it) }, { who = it })
                AmountField(amount, { amount = it }, "Deposit Amount")
                DateButton(date, { date = it }, Modifier.fillMaxWidth())
                TextInput(note, { note = it }, "Note / Memo (optional)")
            }
        },
        confirmButton = {
            TextButton(
                enabled = cents != null && cents > 0 && who.isNotEmpty(),
                onClick = {
                    onSave(Deposit(who, cents!!, date, note.trim()))
                    onDismiss()
                }
            ) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = { onDelete(); onDismiss() }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}

// ---------------------------------------------------------------------------------- fixed costs

@Composable
private fun FixedPage(gs: GroupState, repo: Repository, month: String) {
    val fees = remember(gs, month) { gs.fees[month]?.toSortedMap()?.entries?.toList() ?: emptyList() }
    val activeCount = gs.members.values.count { it.active }
    var editing by remember { mutableStateOf<Pair<String?, Fee?>?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text("Total ${Money.format(fees.sumOf { it.value.amount })}", style = MaterialTheme.typography.titleMedium)
                    Text("House & Fixed Costs", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (gs.isAdmin) AddButton("Add cost", { editing = Pair(null, null) })
            }
        }
        if (!gs.isAdmin) item { Text("Only admins and co-admins can change fixed costs.", style = MaterialTheme.typography.bodySmall) }
        if (fees.isEmpty()) {
            item { Empty("No fixed costs for this month.") }
            if (gs.isAdmin) item {
                OutlinedButton(onClick = { repo.ensureMonth(gs.groupId, month) }, modifier = Modifier.fillMaxWidth()) { Text("Copy from the previous month") }
            }
        }
        items(fees, key = { it.key }) { (id, f) ->
            Section(null, Modifier.clickable(enabled = gs.isAdmin) { editing = Pair(id, f) }) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(f.name, style = MaterialTheme.typography.titleMedium)
                    Text(Money.format(f.amount), style = MaterialTheme.typography.titleMedium)
                }
                if (f.customAmounts.isNotEmpty()) {
                    Text("Custom split per member", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                } else if (activeCount > 0 && f.amount > 0) {
                    Text("Split equally (≈ ${Money.format(f.amount / activeCount)} each)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    editing?.let { (id, old) ->
        FeeDialog(gs, old, { editing = null },
            onSave = { repo.putFee(gs.groupId, month, id ?: Repository.newId(), it) },
            onDelete = if (id != null) ({ repo.deleteFee(gs.groupId, month, id) }) else null)
    }
}

@Composable
private fun FeeDialog(gs: GroupState, old: Fee?, onDismiss: () -> Unit, onSave: (Fee) -> Unit, onDelete: (() -> Unit)?) {
    var name by remember { mutableStateOf(old?.name ?: "") }
    var amount by remember { mutableStateOf(old?.let { Money.toInput(it.amount) } ?: "") }
    val activeMembers = remember(gs) { gs.members.filterValues { it.active }.entries.sortedBy { it.value.name.lowercase() } }

    var isCustom by remember { mutableStateOf(old?.customAmounts?.isNotEmpty() == true) }
    val customInputs = remember {
        androidx.compose.runtime.mutableStateMapOf<String, String>().apply {
            old?.customAmounts?.forEach { (mid, amt) -> put(mid, Money.toInput(amt)) }
        }
    }

    val cents = Money.parse(amount)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (old == null) "Add House Cost" else "Edit House Cost") },
        text = {
            LazyColumn(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    Text("Presets:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf("House rent", "Electricity", "Gas bill", "Water bill", "Cook fee").forEach { preset ->
                            OutlinedButton(
                                onClick = { name = preset },
                                modifier = Modifier.padding(vertical = 2.dp)
                            ) { Text(preset, style = MaterialTheme.typography.labelSmall) }
                        }
                    }
                }
                item { TextInput(name, { name = it }, "Cost Name (e.g. House rent)") }
                item { AmountField(amount, { amount = it }, "Total Amount for group") }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Set custom amount per member", style = MaterialTheme.typography.bodyMedium)
                        androidx.compose.material3.Switch(checked = isCustom, onCheckedChange = { isCustom = it })
                    }
                }
                if (isCustom) {
                    items(activeMembers, key = { it.key }) { (mid, m) ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(m.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            AmountField(
                                value = customInputs[mid] ?: "",
                                onChange = { customInputs[mid] = it },
                                label = "Amount",
                                modifier = Modifier.fillMaxWidth(0.5f)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && (cents != null || isCustom),
                onClick = {
                    val customMap = if (isCustom) {
                        customInputs.mapValues { Money.parse(it.value) ?: 0L }.filterValues { it > 0L }
                    } else emptyMap()
                    val total = if (isCustom && cents == null) customMap.values.sum() else (cents ?: 0L)
                    onSave(Fee(name.trim(), total, customMap))
                    onDismiss()
                }
            ) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = { onDelete(); onDismiss() }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}
