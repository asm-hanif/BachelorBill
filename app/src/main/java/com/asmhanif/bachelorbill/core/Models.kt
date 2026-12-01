package com.asmhanif.bachelorbill.core

import kotlinx.serialization.Serializable

const val ROLE_ADMIN = "ADMIN"
const val ROLE_MEMBER = "MEMBER"

const val STATUS_APPROVED = "APPROVED"
const val STATUS_PENDING = "PENDING"
const val STATUS_REJECTED = "REJECTED"

/**
 * One immutable change ("operation"). The whole group state is derived by folding all ops in
 * hybrid-logical-clock order, so every device converges to the same result no matter in which
 * order ops arrive.
 *
 * o = origin id (unique per device *and* per group membership), s = per-origin sequence number (1,2,3...),
 * t/c = hybrid clock (ms + counter), a = member id of the person who made the change,
 * u = Firebase uid of the writer (set by the server-enforced Firestore rules, never trusted from the payload),
 * k = entity key, d = entity JSON (null = deleted).
 */
@Serializable
data class Op(
    val o: String,
    val s: Long,
    val t: Long,
    val c: Int,
    val a: String,
    val k: String,
    val d: String? = null,
    val u: String = "",
)

val OP_ORDER: Comparator<Op> = compareBy<Op>({ it.t }, { it.c }, { it.o }, { it.s })

object Keys {
    const val CFG = "cfg"
    fun member(id: String) = "m:$id"
    fun meal(memberId: String, date: String) = "meal:$memberId:$date"
    fun expense(id: String) = "x:$id"
    fun fee(month: String, feeId: String) = "fee:$month:$feeId"
    fun notice(id: String) = "n:$id"
    fun deposit(id: String) = "dep:$id"
}

@Serializable
data class Config(
    val name: String,
    /** Minimum meals everyone is billed for (0 = off). A member can override it. */
    val minMeals: Int = 0,
    val breakfast: Boolean = false,
    /** true: rate = market / billable meals (total collected == market). false: rate = market / actual meals. */
    val rateOnBillable: Boolean = true,
)

@Serializable
data class Member(
    val name: String,
    val role: String = ROLE_MEMBER,
    val active: Boolean = true,
    /** Per-member minimum meals override. null = use the group default, 0 = no minimum. */
    val minMeals: Int? = null,
    /** Approval status: APPROVED, PENDING, REJECTED */
    val status: String = STATUS_APPROVED,
    /** true if this member created the group (Primary Admin). */
    val isCreator: Boolean = false,
    /** Firebase uid this member is bound to. Only ops written by this uid may act as this member. */
    val uid: String = "",
)

@Serializable
data class Meal(val b: Int = 0, val l: Int = 0, val d: Int = 0) {
    val total: Int get() = b + l + d
}

/** amount is in minor units (paisa). by = who paid out of pocket (null = common fund). */
@Serializable
data class Expense(
    val date: String,
    val amount: Long,
    val note: String = "",
    val by: String? = null,
    val addedBy: String,
)

@Serializable
data class Fee(
    val name: String,
    val amount: Long,
    /** Custom assigned amounts per member (memberId -> amount in paisa). Empty = split equally among active members without custom amounts. */
    val customAmounts: Map<String, Long> = emptyMap(),
)

@Serializable
data class Notice(val title: String, val body: String, val at: Long, val author: String)

@Serializable
data class Deposit(val member: String, val amount: Long, val date: String, val note: String = "")

val DEFAULT_FEES = listOf(
    "rent" to "House rent",
    "cook" to "Cook fee",
    "gas" to "Gas bill",
    "electricity" to "Electricity bill",
    "water" to "Water bill",
)
