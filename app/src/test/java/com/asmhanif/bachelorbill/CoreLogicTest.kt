package com.asmhanif.bachelorbill

import com.asmhanif.bachelorbill.core.*
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

private fun check(name: String, cond: Boolean) = assertTrue(name, cond)

private val reg = HashMap<String, Any>()
private fun <T : Any> enc(v: T): String { val id = "r" + reg.size; reg[id] = v; return id }
private val reader = object : EntityReader {
    override fun member(json: String) = reg[json] as? Member
    override fun expenseOwner(json: String) = (reg[json] as? Expense)?.addedBy
}

class CoreLogicTest {
@Test
fun billing_sync_permissions_and_crypto() {
    // ---------- money ----------
    check("parse 1250.5", Money.parse("1,250.5") == 125050L)
    check("parse rounds", Money.parse("0.005") == 1L)
    check("parse bad", Money.parse("abc") == null && Money.parse("-5") == null && Money.parse("") == null)
    check("format", Money.format(125050) == "৳1,250.50" && Money.format(100000) == "৳1,000")
    check("toInput", Money.toInput(125050) == "1250.5" && Money.toInput(5) == "0.05" && Money.toInput(300) == "3")
    check("rate", Money.rate(10000, 3) == "৳33.33")

    // ---------- billing: the user's example ----------
    fun bm(id: String, min: Int = 0, active: Boolean = true) = BillMember(id, id, active, min)
    // market 10,000 taka (1,000,000 paisa); A ate 50, B ate 30 (min 40), C ate 20 (min 40)
    val inp = BillInput(
        members = listOf(bm("A", 40), bm("B", 40), bm("C", 40)),
        meals = mapOf("A" to 50, "B" to 30, "C" to 20),
        market = 1_000_000, fees = listOf(Fee("f1", 300_000), Fee("f2", 100_000), Fee("f3", 50_001)),
        deposits = mapOf("A" to 500_000), paidOutOfPocket = mapOf("B" to 20_000), rateOnBillable = true)
    val r = Billing.compute(inp)
    check("billable A/B/C = 50/40/40", r.rows.map { it.billableMeals } == listOf(50, 40, 40))
    check("meal costs sum to market exactly", r.rows.sumOf { it.mealCost } == 1_000_000L)
    check("A pays 50/130 of market", r.rows[0].mealCost == 384_615L || r.rows[0].mealCost == 384_616L)
    check("B and C pay the same (both billed 40)", Math.abs(r.rows[1].mealCost - r.rows[2].mealCost) <= 1)
    check("fixed shares sum exactly", r.rows.sumOf { it.fixedShare } == 450_001L)
    check("totals consistent", r.rows.all { it.total == it.mealCost + it.fixedShare })
    check("balance = deposits + paid - total", r.rows.all { it.balance == it.deposited + it.paid - it.total })
    check("rate meals = billable", r.rateMeals == 130L && r.actualMeals == 100L)

    // rateOnBillable = false: rate = market / actual meals = 10000/100 = 100 per meal
    val r2 = Billing.compute(inp.copy(rateOnBillable = false))
    check("actual-rate: A=5000, B=4000, C=4000", r2.rows.map { it.mealCost } == listOf(500_000L, 400_000L, 400_000L))
    check("actual-rate surplus = 3000", r2.surplus == 300_000L)

    // No minimum -> plain formula: cost = meals * market / totalMeals
    val r3 = Billing.compute(inp.copy(members = listOf(bm("A"), bm("B"), bm("C"))))
    check("no minimum: 50/30/20 of 10000", r3.rows.map { it.mealCost } == listOf(500_000L, 300_000L, 200_000L))
    // zero meals
    val r4 = Billing.compute(inp.copy(meals = emptyMap(), members = listOf(bm("A"), bm("B"))))
    check("zero meals: nothing allocated", r4.rows.all { it.mealCost == 0L } && r4.unallocatedMarket == 1_000_000L)
    // inactive member isn't charged fixed or min
    val r5 = Billing.compute(inp.copy(members = listOf(bm("A", 40), bm("B", 40, active = false), bm("C", 40))))
    check("inactive: no min, no fixed", r5.rows[1].billableMeals == 30 && r5.rows[1].fixedShare == 0L)
    check("inactive: fixed still sums", r5.rows.sumOf { it.fixedShare } == 450_001L)
    // randomized invariant: sum(allocate) == total
    val rnd = Random(7)
    var okAll = true
    repeat(20000) {
        val n = rnd.nextInt(1, 12)
        val w = List(n) { rnd.nextLong(0, 200) }
        val total = rnd.nextLong(0, 5_000_000_000)
        val a = Billing.allocate(total, w, rnd.nextInt(0, 20))
        if (w.sum() > 0 && total > 0) { if (a.sum() != total || a.any { it < 0 }) okAll = false }
        // proportionality within 1 paisa
        if (w.sum() > 0) w.forEachIndexed { i, wi -> val exact = total.toDouble() * wi / w.sum(); if (Math.abs(a[i] - exact) > 1.0) okAll = false }
    }
    check("allocate: exact sum, within 1 paisa, 20k random cases", okAll)

    // ---------- join code / crypto ----------
    val g = GroupSecret.generate()
    val g2 = GroupSecret.fromCode(g.code.lowercase().replace("-", " "))!!
    check("code round trip", g2.groupId == g.groupId && g2.tag == g.tag && g.code.length == 19)
    check("bb://join link", GroupSecret.fromCode(JoinCode.toLink(g.code))!!.groupId == g.groupId)
    check("bad code rejected", GroupSecret.fromCode("1234") == null && GroupSecret.fromCode("UUUU-UUUU-UUUU-UUUU") == null)
    val sealed = g.seal("hello বাংলা".toByteArray())
    check("seal/open", String(g2.open(sealed)!!) == "hello বাংলা")
    check("other group cannot open", GroupSecret.generate().open(sealed) == null)
    check("tamper detected", g.open(sealed.dropLast(2) + "AA") == null)

    // ---------- fold: permissions ----------
    var clk = 0L
    val seqs = HashMap<String, Long>()
    fun op(dev: String, actor: String, k: String, d: Any?, t: Long = ++clk) =
        Op(dev, (seqs.merge(dev, 1L, Long::plus))!!, t, 0, actor, k, d?.let { enc(it) })
    val ops = mutableListOf<Op>()
    ops += op("d1", "adm", Keys.member("adm"), Member("Admin", ROLE_ADMIN))
    ops += op("d1", "adm", Keys.CFG, Config("Mess", 40))
    ops += op("d2", "bob", Keys.member("bob"), Member("Bob"))
    ops += op("d2", "bob", Keys.member("bob"), Member("Bob", ROLE_ADMIN))          // self-promotion: rejected
    ops += op("d2", "bob", Keys.CFG, Config("Hacked"))                               // non-admin cfg: rejected
    ops += op("d2", "bob", Keys.meal("bob", "2026-11-01"), Meal(1, 1, 1))            // own meal: ok
    ops += op("d2", "bob", Keys.meal("adm", "2026-11-01"), Meal(9, 9, 9))            // other's meal: rejected
    ops += op("d1", "adm", Keys.meal("bob", "2026-11-02"), Meal(0, 1, 1))            // admin edits bob's: ok
    ops += op("d2", "bob", Keys.expense("e1"), Expense("2026-11-01", 5000, "rice", null, "bob"))
    ops += op("d2", "bob", Keys.expense("e2"), Expense("2026-11-01", 5000, "spoof", null, "adm")) // spoof owner: rejected
    ops += op("d1", "adm", Keys.fee("2026-11", "rent"), Fee("Rent", 800000))
    ops += op("d2", "bob", Keys.fee("2026-11", "rent"), Fee("Rent", 1))              // non-admin fee: rejected
    ops += op("d1", "adm", Keys.member("adm"), Member("Admin", ROLE_MEMBER))         // last admin demotion: rejected
    ops += op("d1", "adm", Keys.member("bob"), Member("Bob", ROLE_ADMIN))            // promote bob: ok
    ops += op("d2", "bob", Keys.member("adm"), Member("Admin", ROLE_MEMBER))         // now ok (2 admins)
    ops += op("d2", "bob", Keys.CFG, Config("Mess 2", 30))                           // bob is admin: ok
    ops += op("d1", "adm", Keys.CFG, Config("Mess 3", 10))                           // adm lost admin: rejected
    ops += op("d2", "bob", Keys.expense("e1"), null)                                 // delete own expense: ok
    val st = Fold.run(ops, reader)
    fun mem(id: String) = reg[st[Keys.member(id)]!!.d!!] as Member
    check("bob promoted by admin only", mem("bob").role == ROLE_ADMIN)
    check("adm demoted by new admin", mem("adm").role == ROLE_MEMBER)
    check("cfg is last valid (Mess 2)", (reg[st[Keys.CFG]!!.d!!] as Config).name == "Mess 2")
    check("own meal kept, foreign meal rejected", st.containsKey(Keys.meal("bob", "2026-11-01")) && !st.containsKey(Keys.meal("adm", "2026-11-01")))
    check("admin edit of member meal kept", st.containsKey(Keys.meal("bob", "2026-11-02")))
    check("spoofed expense rejected, deleted one gone", !st.containsKey(Keys.expense("e1")) && !st.containsKey(Keys.expense("e2")))
    check("fee only from admin", (reg[st[Keys.fee("2026-11", "rent")]!!.d!!] as Fee).amount == 800000L)

    // ---------- convergence: any arrival order, any chunking -> identical state ----------
    fun fingerprint(m: Map<String, Op>) = m.toSortedMap().map { "${it.key}=${it.value.o}/${it.value.s}" }.joinToString(";")
    val expect = fingerprint(st)
    var conv = true
    repeat(300) {
        val shuffled = ops.shuffled(Random(it))
        val idx = OpIndex(); shuffled.forEach { o -> idx.add(o) }
        if (fingerprint(Fold.run(idx.all(), reader)) != expect) conv = false
    }
    check("300 random arrival orders converge to the same state", conv)

    // ---------- sync via vectors ----------
    val a = OpIndex(); val b = OpIndex()
    ops.filter { it.o == "d1" }.forEach { a.add(it) }
    ops.filter { it.o == "d2" }.forEach { b.add(it) }
    b.missingFor(a.vector()).forEach { a.add(it) }
    a.missingFor(b.vector()).forEach { b.add(it) }
    check("two devices exchange missing ops and match", a.size == ops.size && b.size == ops.size && a.vector() == b.vector())
    check("second exchange sends nothing", a.missingFor(b.vector()).isEmpty() && b.missingFor(a.vector()).isEmpty())
    // gap handling
    val c = OpIndex(); val d1ops = ops.filter { it.o == "d1" }
    c.add(d1ops[0]); c.add(d1ops[2])
    check("gap detected, vector stays contiguous", c.hasGaps() && c.vector()["d1"] == 1L)
    c.add(d1ops[1])
    check("gap closes when missing op arrives", !c.hasGaps() && c.vector()["d1"] == 3L)

    // ---------- hlc ----------
    var wall = 1000L
    val h = Hlc { wall }
    val x1 = h.next(); val x2 = h.next(); wall = 900; val x3 = h.next()
    fun lt(a: Pair<Long, Int>, b: Pair<Long, Int>) = a.first < b.first || (a.first == b.first && a.second < b.second)
    check("hlc monotonic even if wall clock goes back", lt(x1, x2) && lt(x2, x3))
    h.observe(5000, 3); val x4 = h.next()
    check("hlc moves past remote", x4.first > 5000 || (x4.first == 5000L && x4.second > 3))

}
}
