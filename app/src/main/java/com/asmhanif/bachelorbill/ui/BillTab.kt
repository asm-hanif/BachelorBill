package com.asmhanif.bachelorbill.ui

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.asmhanif.bachelorbill.core.BillResult
import com.asmhanif.bachelorbill.core.BillRow
import com.asmhanif.bachelorbill.core.Fee
import com.asmhanif.bachelorbill.core.Money
import com.asmhanif.bachelorbill.data.GroupState
import com.asmhanif.bachelorbill.data.currentMonth
import com.asmhanif.bachelorbill.ui.theme.CreditGreen
import com.asmhanif.bachelorbill.ui.theme.CreditGreenBg
import com.asmhanif.bachelorbill.ui.theme.DueRed
import com.asmhanif.bachelorbill.ui.theme.DueRedBg

@Composable
fun BillTab(gs: GroupState) {
    var month by rememberSaveable { mutableStateOf(currentMonth()) }
    // Recomputed only when the group data or the month changes.
    val bill = remember(gs, month) { gs.bill(month) }
    val monthFees = remember(gs, month) { gs.fees[month]?.values?.sortedBy { it.name.lowercase() } ?: emptyList() }
    val ctx = LocalContext.current
    val minMeals = gs.config?.minMeals ?: 0

    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { MonthBar(month) { month = it } }
        item {
            Section("Month summary") {
                KeyValue("Market cost", Money.format(bill.market))
                
                if (monthFees.isNotEmpty()) {
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    Text("Fixed Costs Breakdown:", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    monthFees.forEach { fee ->
                        KeyValue(fee.name, Money.format(fee.amount))
                    }
                    KeyValue("Total Fixed Costs", Money.format(bill.fixedTotal), strong = true)
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                } else {
                    KeyValue("Fixed costs", Money.format(bill.fixedTotal))
                }

                KeyValue("Meals eaten", bill.actualMeals.toString())
                if (bill.billableMeals != bill.actualMeals) KeyValue("Meals billed (with minimum)", bill.billableMeals.toString())
                KeyValue("Cost per meal", Money.rate(bill.market, bill.rateMeals), strong = true)
                if (minMeals > 0) Text("Minimum meals per member: $minMeals", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (bill.unallocatedMarket > 0) Text(
                    "No meals recorded yet, so ${Money.format(bill.unallocatedMarket)} of market cost is not assigned to anyone.",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                )
                if (bill.surplus > 0) Text(
                    "Because of minimum meals, ${Money.format(bill.surplus)} more than the market cost is collected.",
                    color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (bill.rows.isEmpty()) item { Empty("No members yet.") }
        items(bill.rows, key = { it.member.id }) { row -> MemberBillCard(row, gs.config?.rateOnBillable ?: true, bill) }
        item {
            OutlinedButton(
                onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "${gs.name} – ${monthLabel(month)}")
                        putExtra(Intent.EXTRA_TEXT, reportText(gs.name, month, bill, monthFees))
                    }
                    ctx.startActivity(Intent.createChooser(send, "Share bill"))
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Default.Share, null)
                Text("Share this month's bill", modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
}

@Composable
private fun MemberBillCard(row: BillRow, rateOnBillable: Boolean, bill: BillResult) {
    var open by rememberSaveable(row.member.id) { mutableStateOf(false) }
    Card(
        Modifier.fillMaxWidth().clickable { open = !open },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text(row.member.name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${row.actualMeals} meals" + if (row.billableMeals != row.actualMeals) " (billed ${row.billableMeals})" else "",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(Money.format(row.total), style = MaterialTheme.typography.titleLarge)
                    BalanceText(row.balance)
                }
            }
            if (open) {
                HorizontalDivider()
                KeyValue("Meal cost (${row.billableMeals} × ${Money.rate(bill.market, bill.rateMeals)})", Money.format(row.mealCost))
                KeyValue("Fixed costs share", Money.format(row.fixedShare))
                KeyValue("Total bill", Money.format(row.total), strong = true)
                KeyValue("Deposited", Money.format(row.deposited))
                if (row.paid > 0) KeyValue("Paid for market from own pocket", Money.format(row.paid))
                if (!rateOnBillable && row.billableMeals != row.actualMeals)
                    Text("Rate is based on meals actually eaten.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
fun BalanceText(balance: Long) {
    when {
        balance < 0 -> StatusBadge("Due ${Money.format(-balance)}", DueRedBg, DueRed)
        balance > 0 -> StatusBadge("Refund ${Money.format(balance)}", CreditGreenBg, CreditGreen)
        else -> StatusBadge("Settled", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

fun reportText(group: String, month: String, b: BillResult, fees: List<Fee> = emptyList()): String = buildString {
    appendLine("$group – ${monthLabel(month)}")
    appendLine("Market: ${Money.format(b.market)}")
    if (fees.isNotEmpty()) {
        appendLine("Fixed Costs Breakdown:")
        fees.forEach { appendLine(" - ${it.name}: ${Money.format(it.amount)}") }
        appendLine("Total Fixed Costs: ${Money.format(b.fixedTotal)}")
    } else {
        appendLine("Total Fixed Costs: ${Money.format(b.fixedTotal)}")
    }
    appendLine("Meals: ${b.actualMeals}" + if (b.billableMeals != b.actualMeals) " (billed ${b.billableMeals})" else "")
    appendLine("Per meal: ${Money.rate(b.market, b.rateMeals)}")
    appendLine()
    for (r in b.rows) {
        append("${r.member.name}: ${r.billableMeals} meals, meal ${Money.format(r.mealCost)} + fixed ${Money.format(r.fixedShare)} = ${Money.format(r.total)}")
        append(" | paid ${Money.format(r.deposited + r.paid)} | ")
        appendLine(
            when {
                r.balance < 0 -> "DUE ${Money.format(-r.balance)}"
                r.balance > 0 -> "REFUND ${Money.format(r.balance)}"
                else -> "settled"
            }
        )
    }
}
