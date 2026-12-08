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
fun billing_money_and_allocation() {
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
    check("code round trip", g2.groupId == g.groupId && g.code.length == 19)
    check("bb://join link", GroupSecret.fromCode(JoinCode.toLink(g.code))!!.groupId == g.groupId)
    check("upper-cased web link (QR scan result)", GroupSecret.fromCode(JoinCode.toLink(g.code).uppercase())!!.groupId == g.groupId)
    check("bb://join/ link", GroupSecret.fromCode("bb://join/" + g.code)!!.groupId == g.groupId)
    check("bad code rejected", GroupSecret.fromCode("1234") == null && GroupSecret.fromCode("UUUU-UUUU-UUUU-UUUU") == null)
    val sealed = g.seal("hello বাংলা".toByteArray())
    check("seal/open", String(g2.open(sealed)!!) == "hello বাংলা")
    check("other group cannot open", GroupSecret.generate().open(sealed) == null)
    check("tamper detected", g.open(sealed.dropLast(2) + "AA") == null)

    // ---------- hlc ----------
    var wall = 1000L
    val h = Hlc { wall }
    val x1 = h.next(); val x2 = h.next(); wall = 900; val x3 = h.next()
    fun lt(a: Pair<Long, Int>, b: Pair<Long, Int>) = a.first < b.first || (a.first == b.first && a.second < b.second)
    check("hlc monotonic even if wall clock goes back", lt(x1, x2) && lt(x2, x3))
    h.observe(5000, 3); val x4 = h.next()
    check("hlc moves past remote", x4.first > 5000 || (x4.first == 5000L && x4.second > 3))

    // ---------- op index ----------
    val idx0 = OpIndex()
    check("nextSeq starts at 1", idx0.nextSeq("o") == 1L)
    check("add new", idx0.add(Op("o", 1, 1, 0, "a", "k", null, "u")))
    check("duplicate ignored", !idx0.add(Op("o", 1, 9, 0, "a", "k2", null, "u")) && idx0.size == 1)
    check("nextSeq continues", idx0.nextSeq("o") == 2L)
    check("seq 0 rejected", !idx0.add(Op("o", 0, 1, 0, "a", "k", null, "u")))
}

@Test
fun fold_identity_join_and_permissions() {
    var clk = 0L
    val seqs = HashMap<String, Long>()
    // uid is the writer's Firebase uid (set by the server rules); actor is the claimed member id
    fun op(uid: String, actor: String, k: String, d: Any?, t: Long = ++clk) =
        Op("dev-$uid", (seqs.merge(uid, 1L, Long::plus))!!, t, 0, actor, k, d?.let { enc(it) }, uid)

    val ops = mutableListOf<Op>()
    // creator
    ops += op("uA", "adm", Keys.member("adm"), Member("Admin", ROLE_ADMIN, isCreator = true, uid = "uA"))
    ops += op("uA", "adm", Keys.CFG, Config("Mess", 40))
    // outsiders cannot create a group's first member twice / hijack
    ops += op("uX", "evil", Keys.member("evil"), Member("Evil", ROLE_ADMIN, isCreator = true, uid = "uX"))
    // bob asks to join (pending): accepted
    ops += op("uB", "bob", Keys.member("bob"), Member("Bob", status = STATUS_PENDING, uid = "uB"))
    // bob tries to approve himself: rejected
    ops += op("uB", "bob", Keys.member("bob"), Member("Bob", status = STATUS_APPROVED, uid = "uB"))
    // bob (still pending) cannot write meals
    ops += op("uB", "bob", Keys.meal("bob", "2026-11-01"), Meal(1, 1, 1))
    // someone forges an admin op using the admin's member id but their own uid: rejected
    ops += op("uB", "adm", Keys.member("bob"), Member("Bob", status = STATUS_APPROVED, uid = "uB"))
    ops += op("uB", "adm", Keys.CFG, Config("Hacked"))
    // carol asks to join using bob's name: a pending request may carry a taken name, it must not be lost
    ops += op("uC", "carol2", Keys.member("carol2"), Member("bob", status = STATUS_PENDING, uid = "uC"))
    // carol again with a second member id for the same uid: rejected
    ops += op("uC", "carol3", Keys.member("carol3"), Member("Carol Two", status = STATUS_PENDING, uid = "uC"))
    // admin approves bob: accepted
    ops += op("uA", "adm", Keys.member("bob"), Member("Bob", status = STATUS_APPROVED, uid = "uB"))
    // admin rejects carol: accepted
    ops += op("uA", "adm", Keys.member("carol2"), Member("Carol", status = STATUS_REJECTED, active = false, uid = "uC"))
    // bob writes own meal: ok; foreign meal: rejected
    ops += op("uB", "bob", Keys.meal("bob", "2026-11-01"), Meal(1, 1, 1))
    ops += op("uB", "bob", Keys.meal("adm", "2026-11-01"), Meal(9, 9, 9))
    // bob cannot promote himself, change settings or fees
    ops += op("uB", "bob", Keys.member("bob"), Member("Bob", ROLE_ADMIN, uid = "uB"))
    ops += op("uB", "bob", Keys.CFG, Config("Hacked2"))
    ops += op("uB", "bob", Keys.fee("2026-11", "rent"), Fee("Rent", 1))
    // bob cannot take over someone else's uid or change creator flag via admin op
    ops += op("uA", "adm", Keys.member("bob"), Member("Bob", uid = "uSomeoneElse"))
    // bob renames himself to the admin's name: rejected; to a free name: ok
    ops += op("uB", "bob", Keys.member("bob"), Member("admin", uid = "uB"))
    ops += op("uB", "bob", Keys.member("bob"), Member("Bobby", uid = "uB"))
    // expenses: spoofed owner rejected, own ok
    ops += op("uB", "bob", Keys.expense("e1"), Expense("2026-11-01", 5000, "rice", null, "bob"))
    ops += op("uB", "bob", Keys.expense("e2"), Expense("2026-11-01", 5000, "spoof", null, "adm"))
    ops += op("uA", "adm", Keys.fee("2026-11", "rent"), Fee("Rent", 800000))
    // admin promotes bob, then bob (co-admin) tries to demote / deactivate the creator: rejected
    ops += op("uA", "adm", Keys.member("bob"), Member("Bobby", ROLE_ADMIN, uid = "uB"))
    ops += op("uB", "bob", Keys.member("adm"), Member("Admin", ROLE_MEMBER, isCreator = true, uid = "uA"))
    ops += op("uB", "bob", Keys.member("adm"), Member("Admin", ROLE_ADMIN, active = false, isCreator = true, uid = "uA"))
    ops += op("uB", "bob", Keys.CFG, Config("Mess 2", 30))
    // admin re-approves carol (changed mind): accepted, and now her meals count
    ops += op("uA", "adm", Keys.member("carol2"), Member("Carol", status = STATUS_APPROVED, active = true, uid = "uC"))
    ops += op("uC", "carol2", Keys.meal("carol2", "2026-11-03"), Meal(1, 0, 1))
    // carol leaves (deactivates herself): ok; cannot switch herself back on
    ops += op("uC", "carol2", Keys.member("carol2"), Member("Carol", active = false, uid = "uC"))
    ops += op("uC", "carol2", Keys.member("carol2"), Member("Carol", active = true, uid = "uC"))

    val st = Fold.run(ops, reader)
    fun mem(id: String) = st[Keys.member(id)]?.d?.let { reg[it] as Member }

    check("creator exists and is admin", mem("adm")!!.role == ROLE_ADMIN && mem("adm")!!.isCreator && mem("adm")!!.active)
    check("second group creator rejected", mem("evil") == null)
    check("bob joined, approved by admin, renamed, promoted", mem("bob")!!.status == STATUS_APPROVED && mem("bob")!!.name == "Bobby" && mem("bob")!!.role == ROLE_ADMIN)
    check("bob's uid binding never changed", mem("bob")!!.uid == "uB")
    check("pending request with a taken name is kept (not silently lost)", mem("carol2") != null)
    check("one member per uid", mem("carol3") == null)
    check("carol approved after reconsideration, then left", mem("carol2")!!.status == STATUS_APPROVED && !mem("carol2")!!.active)
    check("self re-activation rejected", !mem("carol2")!!.active)
    check("cfg: only legitimate admin ops", (reg[st[Keys.CFG]!!.d!!] as Config).name == "Mess 2")
    check("own meal kept, foreign meal rejected", st.containsKey(Keys.meal("bob", "2026-11-01")) && !st.containsKey(Keys.meal("adm", "2026-11-01")))
    check("meal of re-approved carol kept", st.containsKey(Keys.meal("carol2", "2026-11-03")))
    check("spoofed expense rejected, own kept", st.containsKey(Keys.expense("e1")) && !st.containsKey(Keys.expense("e2")))
    check("fee only from admin", (reg[st[Keys.fee("2026-11", "rent")]!!.d!!] as Fee).amount == 800000L)

    // a pending member's meal is not valid before approval
    val early = Fold.run(ops.take(6), reader)
    check("pending member cannot add meals", !early.containsKey(Keys.meal("bob", "2026-11-01")))

    // ---------- convergence: any arrival order -> identical state ----------
    fun fingerprint(m: Map<String, Op>) = m.toSortedMap().map { "${it.key}=${it.value.o}/${it.value.s}" }.joinToString(";")
    val expect = fingerprint(st)
    var conv = true
    repeat(300) {
        val shuffled = ops.shuffled(Random(it))
        val idx = OpIndex(); shuffled.forEach { o -> idx.add(o) }
        if (fingerprint(Fold.run(idx.all(), reader)) != expect) conv = false
    }
    check("300 random arrival orders converge to the same state", conv)

    // ---------- a join request is valid even if the joiner's clock is behind the creator's (sent instantly, before any download) ----------
    val skew = listOf(
        Op("dev-uB", 1, 5, 0, "bob", Keys.member("bob"), enc(Member("Bob", status = STATUS_PENDING, uid = "uB")), "uB"),
        Op("dev-uA", 1, 10, 0, "adm", Keys.member("adm"), enc(Member("Admin", ROLE_ADMIN, isCreator = true, uid = "uA")), "uA"),
        Op("dev-uA", 2, 11, 0, "adm", Keys.CFG, enc(Config("Mess")), "uA"),
        // the admin saw the request (clock moves past it) and approves
        Op("dev-uA", 3, 12, 0, "adm", Keys.member("bob"), enc(Member("Bob", status = STATUS_APPROVED, uid = "uB")), "uA"),
    )
    val sk = Fold.run(skew, reader)
    check("join op stamped before creation is accepted", (sk[Keys.member("bob")]?.d?.let { reg[it] as Member })?.status == STATUS_APPROVED)
    check("creator and settings survive that ordering", sk.containsKey(Keys.member("adm")) && sk.containsKey(Keys.CFG))
    val skewOnlyJoin = Fold.run(skew.take(2), reader)
    check("...and shows up as pending for the admin", (skewOnlyJoin[Keys.member("bob")]?.d?.let { reg[it] as Member })?.status == STATUS_PENDING)
    check("join request alone (group data missing) is not a group", Fold.run(skew.take(1), reader).isEmpty())
    var skewConv = true
    repeat(50) { if (Fold.run(skew.shuffled(Random(it)), reader).keys != sk.keys) skewConv = false }
    check("skewed ops converge in any order", skewConv)

    // ---------- names: unique among approved members; a pending request with a taken name can still be approved once renamed ----------
    val nm = listOf(
        Op("dev-uA", 1, 1, 0, "adm", Keys.member("adm"), enc(Member("Admin", ROLE_ADMIN, isCreator = true, uid = "uA")), "uA"),
        Op("dev-uA", 2, 2, 0, "adm", Keys.CFG, enc(Config("Mess")), "uA"),
        Op("dev-uS", 1, 3, 0, "sam", Keys.member("sam"), enc(Member("Sam", status = STATUS_PENDING, uid = "uS")), "uS"),
        Op("dev-uA", 3, 4, 0, "adm", Keys.member("sam"), enc(Member("Sam", status = STATUS_APPROVED, uid = "uS")), "uA"),
        Op("dev-uT", 1, 5, 0, "tom", Keys.member("tom"), enc(Member("sam", status = STATUS_PENDING, uid = "uT")), "uT"),
        Op("dev-uA", 4, 6, 0, "adm", Keys.member("tom"), enc(Member("sam", status = STATUS_APPROVED, uid = "uT")), "uA"),
    )
    val n1 = Fold.run(nm, reader)
    check("duplicate-name request accepted as pending", (n1[Keys.member("tom")]?.d?.let { reg[it] as Member })?.status == STATUS_PENDING)
    val n2 = Fold.run(nm + Op("dev-uA", 5, 7, 0, "adm", Keys.member("tom"), enc(Member("sam (2)", status = STATUS_APPROVED, uid = "uT")), "uA"), reader)
    check("approved once renamed", (n2[Keys.member("tom")]?.d?.let { reg[it] as Member })?.status == STATUS_APPROVED)
}
}
