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
 * Identity: every member is bound to the Firebase uid that created it. An op only counts as made by
 * member `a` when the (server-verified) writer uid `u` equals that member's bound uid, so nobody can
 * act as somebody else even if they know the member id.
 *
 *  - group settings, fixed costs, notices, deposits, roles, minimum meals : admins only
 *  - meals : the member themself or an admin
 *  - market expenses : any member adds; only an admin or the adder edits/deletes
 *  - joining : a user can only ever create their own member entry, and only as a PENDING plain member;
 *              an admin approves/rejects it. A member can rename themself or leave (deactivate), nothing else.
 *              A join request is valid no matter what the joiner's clock says and without the joiner having
 *              downloaded anything first, so it can be sent the moment the code is entered.
 *  - the first member of a group is its creator and admin; the creator and the last admin can never lose admin
 *  - member names are unique among APPROVED active members. A pending request may carry a name that is already
 *    taken (the admin's approval renames it, e.g. "Rahim (2)"), so such a request is never silently lost.
 */
object Fold {
    fun run(ops: Collection<Op>, reader: EntityReader): Map<String, Op> {
        val out = HashMap<String, Op>()
        val members = HashMap<String, Member>()

        fun live(m: Member?) = m != null && m.active && m.status == STATUS_APPROVED
        fun adminM(m: Member?) = live(m) && m!!.role == ROLE_ADMIN
        /** The member this op really acts as (actor id + matching bound uid), or null. */
        fun actor(op: Op): Member? = members[op.a]?.takeIf { op.u.isNotEmpty() && it.uid == op.u }
        fun isAdmin(op: Op) = adminM(actor(op))
        fun isMember(op: Op) = live(actor(op))
        fun adminCount() = members.values.count { adminM(it) }
        fun nameFree(id: String, name: String) = members.none { (mid, m) ->
            mid != id && live(m) && m.name.trim().equals(name.trim(), ignoreCase = true)
        }
        fun nameOk(id: String, m: Member) = !live(m) || nameFree(id, m.name)

        fun isCreatorEntry(op: Op): Boolean {
            if (!op.k.startsWith("m:") || op.u.isEmpty()) return false
            val nm = op.d?.let { reader.member(it) } ?: return false
            return op.a == op.k.substring(2) && nm.uid == op.u && nm.name.isNotBlank() && nm.role == ROLE_ADMIN &&
                nm.active && nm.status == STATUS_APPROVED && nm.isCreator
        }

        // The group's creation entry always comes first. A phone whose clock is behind the creator's can then
        // still have its join request (stamped "earlier") accepted instead of dropped.
        val sorted = ops.sortedWith(OP_ORDER)
        val creatorAt = sorted.indexOfFirst { isCreatorEntry(it) }
        val ordered = if (creatorAt > 0) {
            ArrayList<Op>(sorted.size).also { l -> l.add(sorted[creatorAt]); sorted.forEachIndexed { i, o -> if (i != creatorAt) l.add(o) } }
        } else sorted

        for (op in ordered) {
            val k = op.k
            val ok: Boolean = when {
                k == Keys.CFG -> isAdmin(op) && op.d != null

                k.startsWith("m:") -> {
                    val id = k.substring(2)
                    val nm = op.d?.let { reader.member(it) }
                    val ex = members[id]
                    when {
                        nm == null || nm.name.isBlank() || op.u.isEmpty() -> false
                        // the very first member creates the group
                        members.isEmpty() ->
                            op.a == id && nm.uid == op.u && nm.role == ROLE_ADMIN && nm.active &&
                                nm.status == STATUS_APPROVED && nm.isCreator
                        // somebody asks to join: only for themself, only pending, one entry per uid
                        ex == null ->
                            op.a == id && nm.uid == op.u && members.values.none { it.uid == op.u } &&
                                nm.role == ROLE_MEMBER && nm.active && nm.status == STATUS_PENDING &&
                                nm.minMeals == null && !nm.isCreator
                        // identity and creator flag can never change
                        nm.uid != ex.uid || nm.isCreator != ex.isCreator -> false
                        isAdmin(op) -> {
                            val losesAdmin = adminM(ex) && !adminM(nm)
                            !(losesAdmin && (ex.isCreator || adminCount() <= 1)) && nameOk(id, nm)
                        }
                        // a member editing their own record: rename, or leave (deactivate) - nothing else
                        op.a == id && actor(op) != null ->
                            nm.role == ex.role && nm.minMeals == ex.minMeals && nm.status == ex.status &&
                                (nm.active == ex.active || (!nm.active && ex.active && !ex.isCreator)) &&
                                nameOk(id, nm)
                        else -> false
                    }
                }

                k.startsWith("meal:") -> {
                    val mid = k.split(":").getOrNull(1)
                    mid != null && isMember(op) && (op.a == mid || isAdmin(op)) && members[mid] != null
                }

                k.startsWith("x:") -> {
                    if (!isMember(op)) false
                    else {
                        val exOwner = out[k]?.d?.let { reader.expenseOwner(it) }
                        if (op.d == null) exOwner != null && (isAdmin(op) || exOwner == op.a)
                        else {
                            val newOwner = reader.expenseOwner(op.d)
                            if (newOwner == null) false
                            else if (exOwner == null) newOwner == op.a
                            else newOwner == exOwner && (isAdmin(op) || exOwner == op.a)
                        }
                    }
                }

                k.startsWith("fee:") || k.startsWith("n:") || k.startsWith("dep:") -> isAdmin(op)

                else -> false
            }
            if (!ok) continue

            if (op.d == null) out.remove(k) else out[k] = op
            if (k.startsWith("m:")) op.d?.let { d -> reader.member(d)?.let { members[k.substring(2)] = it } }
        }
        return out
    }
}
