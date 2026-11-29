package com.asmhanif.bachelorbill.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.asmhanif.bachelorbill.core.Meal
import com.asmhanif.bachelorbill.data.GroupState
import com.asmhanif.bachelorbill.data.Repository
import com.asmhanif.bachelorbill.data.currentMonth
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

@Composable
fun MealsTab(gs: GroupState, repo: Repository) {
    var month by rememberSaveable { mutableStateOf(currentMonth()) }
    val ym = remember(month) { runCatching { YearMonth.parse(month) }.getOrDefault(YearMonth.now()) }
    val daysInMonth = ym.lengthOfMonth()
    val todayStr = LocalDate.now().toString()

    val monthMeals = remember(gs, month) { gs.mealsInMonth(month) }
    val breakfast = gs.config?.breakfast == true
    val people = remember(gs) { gs.members.filterValues { it.active }.entries.sortedBy { it.value.name.lowercase() } }

    // Optimistic values so quick repeated taps never lose a click
    val pending = remember { mutableStateMapOf<String, Meal>() }
    LaunchedEffect(gs) { pending.clear() }

    // List of dates for the month (sorted with today/latest at top)
    val dates = remember(ym) {
        (1..daysInMonth).map { day -> ym.atDay(day).toString() }.reversed()
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { MonthBar(month) { month = it } }

        item {
            Section("Monthly Meals Summary") {
                people.forEach { (id, m) ->
                    val total = monthMeals[id] ?: 0
                    val min = gs.minFor(m)
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(m.name + if (id == gs.myId) " (you)" else "", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "$total meals" + if (min > 0) " (min $min)" else "",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }

        item {
            Text(
                if (gs.isAdmin) "All days of ${monthLabel(month)} below. Scroll to any day to view or edit meals."
                else "Scroll to any day below to view or edit your meals.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (people.isEmpty()) {
            item { Empty("No active members in group.") }
        } else {
            items(dates, key = { it }) { date ->
                val dayNum = date.takeLast(2).toIntOrNull() ?: 1
                val dayDate = runCatching { LocalDate.parse(date) }.getOrNull()
                val dayOfWeekStr = dayDate?.dayOfWeek?.name?.take(3)?.lowercase()?.replaceFirstChar { it.uppercase() } ?: ""
                val isToday = date == todayStr

                DayMealsCard(
                    date = date,
                    dayNum = dayNum,
                    dayOfWeek = dayOfWeekStr,
                    isToday = isToday,
                    breakfast = breakfast,
                    people = people,
                    gs = gs,
                    pending = pending,
                    repo = repo
                )
            }
        }
    }
}

@Composable
private fun DayMealsCard(
    date: String,
    dayNum: Int,
    dayOfWeek: String,
    isToday: Boolean,
    breakfast: Boolean,
    people: List<Map.Entry<String, com.asmhanif.bachelorbill.core.Member>>,
    gs: GroupState,
    pending: MutableMap<String, Meal>,
    repo: Repository
) {
    var expanded by rememberSaveable(date) { mutableStateOf(isToday) }

    val dayTotalMeals = people.sumOf { (id, _) ->
        val key = "$id|$date"
        (pending[key] ?: gs.mealOn(id, date)).total
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (isToday) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
            else MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Day $dayNum ($dayOfWeek)",
                        style = MaterialTheme.typography.titleMedium,
                        color = if (isToday) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                    )
                    if (isToday) Badge("Today")
                }
                Text(
                    "$dayTotalMeals meals total",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    HorizontalDivider()

                    if (gs.isAdmin) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    people.forEach { (id, _) ->
                                        val key = "$id|$date"
                                        val current = pending[key] ?: gs.mealOn(id, date)
                                        val updated = current.copy(l = 1)
                                        pending[key] = updated
                                        repo.setMeal(gs.groupId, id, date, updated)
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("Set Lunch = 1", style = MaterialTheme.typography.labelSmall) }

                            OutlinedButton(
                                onClick = {
                                    people.forEach { (id, _) ->
                                        val key = "$id|$date"
                                        val current = pending[key] ?: gs.mealOn(id, date)
                                        val updated = current.copy(d = 1)
                                        pending[key] = updated
                                        repo.setMeal(gs.groupId, id, date, updated)
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("Set Dinner = 1", style = MaterialTheme.typography.labelSmall) }
                        }
                    }

                    people.forEach { (id, m) ->
                        val key = "$id|$date"
                        val meal = pending[key] ?: gs.mealOn(id, date)
                        val editable = gs.isAdmin || id == gs.myId

                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                m.name + if (id == gs.myId) " (you)" else "",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                fun set(n: Meal) { pending[key] = n; repo.setMeal(gs.groupId, id, date, n) }
                                if (breakfast) SlotStepper("B", meal.b, editable) { set(meal.copy(b = it)) }
                                SlotStepper("L", meal.l, editable) { set(meal.copy(l = it)) }
                                SlotStepper("D", meal.d, editable) { set(meal.copy(d = it)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SlotStepper(label: String, value: Int, enabled: Boolean, onChange: (Int) -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Stepper(value, enabled, onChange)
    }
}
