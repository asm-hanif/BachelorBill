package com.asmhanif.bachelorbill.core

data class BillMember(
    val id: String,
    val name: String,
    val active: Boolean,
    /** Effective minimum meals for this member (already resolved: member override or group default). */
    val minMeals: Int,
)

data class BillInput(
    val members: List<BillMember>,
    /** Actual meals eaten this month per member id. */
    val meals: Map<String, Int>,
    /** Total market cost (paisa). */
    val market: Long,
    /** Fixed monthly costs (paisa & custom splits). */
    val fees: List<Fee>,
    val deposits: Map<String, Long>,
    /** Market money a member paid out of pocket (paisa). */
    val paidOutOfPocket: Map<String, Long>,
    val rateOnBillable: Boolean,
)

data class BillRow(
    val member: BillMember,
    val actualMeals: Int,
    val billableMeals: Int,
    val mealCost: Long,
    val fixedShare: Long,
    val total: Long,
    val deposited: Long,
    val paid: Long,
    /** credit - total. Positive: group owes the member. Negative: member still has to pay. */
    val balance: Long,
)

data class BillResult(
    val rows: List<BillRow>,
    val market: Long,
    val fixedTotal: Long,
    val actualMeals: Long,
    val billableMeals: Long,
    /** Meals used as the divisor of the per-meal rate. */
    val rateMeals: Long,
    /** Market cost nobody could be charged for because there are no meals at all. */
    val unallocatedMarket: Long,
    /** Extra money collected above market cost (only when rateOnBillable=false and minimums apply). */
    val surplus: Long,
)

object Billing {

    /**
     * Splits [total] across [weights] proportionally using integer maths (largest remainder method),
     * so the parts always add up to exactly [total]. Ties are broken by position, starting at [rotate].
     */
    fun allocate(total: Long, weights: List<Long>, rotate: Int = 0): List<Long> {
        val n = weights.size
        if (n == 0) return emptyList()
        val sum = weights.sum()
        if (sum <= 0L || total <= 0L) return List(n) { 0L }
        val base = LongArray(n) { Math.multiplyExact(total, weights[it]) / sum }
        val rem = LongArray(n) { Math.multiplyExact(total, weights[it]) % sum }
        var left = total - base.sum()
        val order = (0 until n).sortedWith(
            compareByDescending<Int> { rem[it] }.thenBy { ((it - rotate) % n + n) % n }
        )
        for (i in order) {
            if (left <= 0L) break
            if (weights[i] > 0L) { base[i] += 1; left-- }
        }
        return base.toList()
    }

    fun compute(input: BillInput): BillResult {
        val ms = input.members.sortedBy { it.name.lowercase() + it.id }
        val actual = ms.map { (input.meals[it.id] ?: 0).coerceAtLeast(0) }
        val billable = ms.mapIndexed { i, m -> if (m.active) maxOf(actual[i], m.minMeals) else actual[i] }
        val totalActual = actual.sumOf { it.toLong() }
        val totalBillable = billable.sumOf { it.toLong() }

        val rateMeals = if (input.rateOnBillable) totalBillable else totalActual
        val mealCost: List<Long>
        var unallocated = 0L
        var surplus = 0L
        if (rateMeals <= 0L) {
            mealCost = List(ms.size) { 0L }
            unallocated = input.market
        } else if (input.rateOnBillable) {
            mealCost = allocate(input.market, billable.map { it.toLong() })
        } else {
            // rate = market / actual meals; each person pays billable * rate (rounded half-up to the paisa)
            mealCost = billable.map { b ->
                (Math.multiplyExact(b.toLong(), input.market) * 2 + rateMeals) / (2 * rateMeals)
            }
            surplus = (mealCost.sum() - input.market).coerceAtLeast(0L)
        }

        val activeIdx = ms.indices.filter { ms[it].active }
        val fixed = LongArray(ms.size)
        input.fees.forEachIndexed { fi, fee ->
            if (fee.customAmounts.isNotEmpty()) {
                var allocatedSum = 0L
                val noCustomActiveIdx = ArrayList<Int>()
                ms.forEachIndexed { mi, m ->
                    val custom = fee.customAmounts[m.id]
                    if (custom != null) {
                        fixed[mi] += custom
                        allocatedSum += custom
                    } else if (m.active) {
                        noCustomActiveIdx.add(mi)
                    }
                }
                val remainingFee = (fee.amount - allocatedSum).coerceAtLeast(0L)
                if (noCustomActiveIdx.isNotEmpty() && remainingFee > 0L) {
                    val parts = allocate(remainingFee, noCustomActiveIdx.map { 1L }, rotate = fi)
                    noCustomActiveIdx.forEachIndexed { pi, mi -> fixed[mi] += parts[pi] }
                }
            } else {
                val parts = allocate(fee.amount, activeIdx.map { 1L }, rotate = fi)
                activeIdx.forEachIndexed { pi, mi -> fixed[mi] += parts[pi] }
            }
        }
        val fixedTotal = input.fees.sumOf { it.amount }
        // If nobody is active the fixed costs can't be split; they simply stay unallocated.

        val rows = ms.mapIndexed { i, m ->
            val dep = input.deposits[m.id] ?: 0L
            val paid = input.paidOutOfPocket[m.id] ?: 0L
            val total = mealCost[i] + fixed[i]
            BillRow(m, actual[i], billable[i], mealCost[i], fixed[i], total, dep, paid, dep + paid - total)
        }
        return BillResult(rows, input.market, fixedTotal, totalActual, totalBillable, rateMeals, unallocated, surplus)
    }
}
