package com.asmhanif.bachelorbill.data

import com.asmhanif.bachelorbill.core.*
import kotlinx.serialization.decodeFromString
import java.time.YearMonth

/** Typed, ready-to-render view of one group, derived from the op log. Immutable. */
class GroupState(
    val groupId: String,
    val secret: GroupSecret,
    val myId: String?,
    private val fallbackName: String,
    val config: Config?,
    val members: Map<String, Member>,
    /** memberId -> (yyyy-MM-dd -> meal) */
    val meals: Map<String, Map<String, Meal>>,
    val expenses: Map<String, Expense>,
    /** yyyy-MM -> (feeId -> fee) */
    val fees: Map<String, Map<String, Fee>>,
    val notices: Map<String, Notice>,
    val deposits: Map<String, Deposit>,
) {
    val name: String get() = config?.name?.takeIf { it.isNotBlank() } ?: fallbackName.ifBlank { "Group" }
    val me: Member? get() = myId?.let { members[it] }
    val isApproved: Boolean get() = me?.let { it.status == STATUS_APPROVED } == true
    val isRejected: Boolean get() = me?.status == STATUS_REJECTED
    /** Approved by an admin but switched off (removed, or left the group). */
    val isDeactivated: Boolean get() = me?.let { it.status == STATUS_APPROVED && !it.active } == true
    val isAdmin: Boolean get() = me?.let { it.role == ROLE_ADMIN && it.active && it.status == STATUS_APPROVED } == true
    val isCreator: Boolean get() = me?.isCreator == true
    val synced: Boolean get() = config != null && members.isNotEmpty()

    /** Everybody an admin has accepted (including people who were later switched off). */
    val approvedMembers: Map<String, Member> get() = members.filterValues { it.status == STATUS_APPROVED }
    /** Approved and switched on: the people who eat, pay and are billed. */
    val activeMembers: Map<String, Member> get() = members.filterValues { it.status == STATUS_APPROVED && it.active }
    val pendingMembers: Map<String, Member> get() = members.filterValues { it.status == STATUS_PENDING && it.active }
    val rejectedMembers: Map<String, Member> get() = members.filterValues { it.status == STATUS_REJECTED }

    fun nameOf(id: String?): String = members[id]?.name ?: "—"
    fun minFor(m: Member): Int = m.minMeals ?: config?.minMeals ?: 0
    fun mealOn(memberId: String, date: String): Meal = meals[memberId]?.get(date) ?: Meal()

    fun mealsInMonth(month: String): Map<String, Int> =
        meals.mapValues { (_, byDate) -> byDate.entries.filter { it.key.startsWith(month) }.sumOf { it.value.total } }

    fun expensesIn(month: String): List<Expense> = expenses.filterValues { it.date.startsWith(month) }.values.toList()

    fun bill(month: String): BillResult {
        val meals = mealsInMonth(month)
        val monthExpenses = expensesIn(month)
        val dep = HashMap<String, Long>()
        for (d in deposits.values) if (d.date.startsWith(month)) dep.merge(d.member, d.amount, Long::plus)
        val paid = HashMap<String, Long>()
        for (e in monthExpenses) e.by?.let { paid.merge(it, e.amount, Long::plus) }
        val participants = members.filter { (id, m) ->
            m.status == STATUS_APPROVED &&
                (m.active || (meals[id] ?: 0) > 0 || (dep[id] ?: 0) > 0 || (paid[id] ?: 0) > 0)
        }.map { (id, m) -> BillMember(id, m.name, m.active, minFor(m)) }
        return Billing.compute(
            BillInput(
                members = participants,
                meals = meals,
                market = monthExpenses.sumOf { it.amount },
                fees = fees[month]?.toSortedMap()?.values?.toList() ?: emptyList(),
                deposits = dep,
                paidOutOfPocket = paid,
                rateOnBillable = config?.rateOnBillable ?: true,
            )
        )
    }

    companion object {
        fun build(
            groupId: String, secret: GroupSecret, myId: String?, fallbackName: String, folded: Map<String, Op>,
        ): GroupState {
            var cfg: Config? = null
            val members = HashMap<String, Member>()
            val meals = HashMap<String, HashMap<String, Meal>>()
            val expenses = HashMap<String, Expense>()
            val fees = HashMap<String, HashMap<String, Fee>>()
            val notices = HashMap<String, Notice>()
            val deposits = HashMap<String, Deposit>()
            for ((k, op) in folded) {
                val d = op.d ?: continue
                try {
                    when {
                        k == Keys.CFG -> cfg = AppJson.decodeFromString<Config>(d)
                        k.startsWith("m:") -> members[k.substring(2)] = AppJson.decodeFromString<Member>(d)
                        k.startsWith("meal:") -> {
                            val p = k.split(":")
                            meals.getOrPut(p[1]) { HashMap() }[p[2]] = AppJson.decodeFromString<Meal>(d)
                        }
                        k.startsWith("x:") -> expenses[k.substring(2)] = AppJson.decodeFromString<Expense>(d)
                        k.startsWith("fee:") -> {
                            val p = k.split(":")
                            fees.getOrPut(p[1]) { HashMap() }[p[2]] = AppJson.decodeFromString<Fee>(d)
                        }
                        k.startsWith("n:") -> notices[k.substring(2)] = AppJson.decodeFromString<Notice>(d)
                        k.startsWith("dep:") -> deposits[k.substring(4)] = AppJson.decodeFromString<Deposit>(d)
                    }
                } catch (_: Exception) {
                    // a malformed entity is skipped instead of crashing the app
                }
            }
            return GroupState(groupId, secret, myId, fallbackName, cfg, members, meals, expenses, fees, notices, deposits)
        }
    }
}

fun currentMonth(): String = YearMonth.now().toString()
fun shiftMonth(month: String, by: Long): String = YearMonth.parse(month).plusMonths(by).toString()
