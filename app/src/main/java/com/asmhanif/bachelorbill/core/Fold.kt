package com.asmhanif.bachelorbill.core

/** Decoding hooks the fold needs for permission checks (kept separate so the logic is unit-testable). */
interface EntityReader {
    fun member(json: String): Member?
    fun expenseOwner(json: String): String?
}

/**
 * Deterministically turns a set of ops into the current state (latest valid op per key), enforcing
 * who is allowed to change what. Same ops in => same state out, on every device.
 *
 *  - group settings, fixed costs, notices, deposits, roles, minimum meals : admins only
 *  - meals : the member themself or an admin
 *  - market expenses : any member adds; only an admin or the adder edits/deletes
 *  - a member may join (as plain member) or rename themself; the very first member becomes admin
 *  - the last admin can never be removed
 */
object Fold {
    fun run(ops: Collection<Op>, reader: EntityReader): Map<String, Op> {
        val out = HashMap<String, Op>()
        val members = HashMap<String, Member>()

        fun isAdmin(id: String) = members[id]?.let { it.role == ROLE_ADMIN && it.active && it.status == STATUS_APPROVED } == true
        fun isMember(id: String) = members[id]?.let { it.active && it.status == STATUS_APPROVED } == true
        fun adminCount() = members.values.count { it.role == ROLE_ADMIN && it.active && it.status == STATUS_APPROVED }

        for (op in ops.sortedWith(OP_ORDER)) {
            val k = op.k
            val ok: Boolean = when {
                k == Keys.CFG -> isAdmin(op.a) && op.d != null

                k.startsWith("m:") -> {
                    val id = k.substring(2)
                    val nm = op.d?.let { reader.member(it) }
                    val ex = members[id]
                    if (nm == null || nm.name.isBlank()) false
                    else if (members.isEmpty()) op.a == id && nm.role == ROLE_ADMIN && nm.active && nm.status == STATUS_APPROVED
                    else if (isAdmin(op.a)) {
                        val losesAdmin = ex != null && ex.role == ROLE_ADMIN && ex.active && ex.status == STATUS_APPROVED &&
                            !(nm.role == ROLE_ADMIN && nm.active && nm.status == STATUS_APPROVED)
                        !(losesAdmin && adminCount() <= 1)
                    } else if (op.a == id) {
                        if (ex == null) nm.role == ROLE_MEMBER && nm.active && nm.minMeals == null
                        else nm.role == ex.role && nm.active == ex.active && nm.minMeals == ex.minMeals && nm.status == ex.status
                    } else false
                }

                k.startsWith("meal:") -> {
                    val mid = k.split(":").getOrNull(1)
                    op.d != null && mid != null && isMember(op.a) && (op.a == mid || isAdmin(op.a)) && isMember(mid)
                }

                k.startsWith("x:") -> {
                    if (!isMember(op.a)) false
                    else {
                        val exOwner = out[k]?.d?.let { reader.expenseOwner(it) }
                        if (op.d == null) exOwner != null && (isAdmin(op.a) || exOwner == op.a)
                        else {
                            val newOwner = reader.expenseOwner(op.d)
                            if (newOwner == null) false
                            else if (exOwner == null) newOwner == op.a
                            else newOwner == exOwner && (isAdmin(op.a) || exOwner == op.a)
                        }
                    }
                }

                k.startsWith("fee:") || k.startsWith("n:") -> isAdmin(op.a)
                k.startsWith("dep:") -> isMember(op.a) || isAdmin(op.a)

                else -> false
            }
            if (!ok) continue

            if (op.d == null) out.remove(k) else out[k] = op
            if (k.startsWith("m:")) op.d?.let { d -> reader.member(d)?.let { members[k.substring(2)] = it } }
        }
        return out
    }
}
