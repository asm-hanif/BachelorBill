package com.asmhanif.bachelorbill.data

import android.content.Context
import com.asmhanif.bachelorbill.core.*
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.SecureRandom
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

data class NoticeEvent(val groupId: String, val groupName: String, val notice: Notice, val id: String)

/**
 * Single source of truth. Everything lives in files inside the app's private storage
 * (no database server, no cloud). All writes run on one background thread, so ops are numbered
 * and stored in order and the UI thread is never blocked by disk work.
 */
class Repository(context: Context) {
    private val root = File(context.filesDir, "bb").also { it.mkdirs() }
    private val metaFile = File(root, "meta.json")
    private val exec = Executors.newSingleThreadExecutor { Thread(it, "bb-store").apply { priority = Thread.NORM_PRIORITY } }
    private val dispatcher = exec.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    private val _meta = MutableStateFlow(PersistedMeta())
    val meta: StateFlow<PersistedMeta> = _meta.asStateFlow()

    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    private val _states = MutableStateFlow<Map<String, GroupState>>(emptyMap())
    val states: StateFlow<Map<String, GroupState>> = _states.asStateFlow()

    private val _events = MutableSharedFlow<NoticeEvent>(extraBufferCapacity = 32)
    val events: SharedFlow<NoticeEvent> = _events.asSharedFlow()

    private val stores = ConcurrentHashMap<String, GroupStore>()

    /** Set by the sync engine; called after every local change so it can be pushed to peers at once. */
    @Volatile var opSink: ((groupId: String, ops: List<Op>) -> Unit)? = null

    val deviceId: String get() = _meta.value.deviceId

    init {
        scope.launch {
            var m = runCatching { AppJson.decodeFromString<PersistedMeta>(metaFile.readText()) }
                .getOrDefault(PersistedMeta())
            if (m.deviceId.isBlank()) m = m.copy(deviceId = randomId(6))
            // Drop groups whose code can no longer be parsed (should never happen).
            m = m.copy(groups = m.groups.filter { GroupSecret.fromCode(it.code) != null })
            _meta.value = m
            for (g in m.groups) openStore(g)
            if (m.active == null || m.groups.none { groupIdOf(it) == m.active }) {
                setMeta { it.copy(active = m.groups.firstOrNull()?.let { groupIdOf(it) }) }
            } else saveMeta()
            _ready.value = true
        }
    }

    // ------------------------------------------------------------------ lookups used by sync

    fun secrets(): List<GroupSecret> = stores.values.map { it.secret }
    fun store(groupId: String): GroupStore? = stores[groupId]
    fun storeByTag(tag: String): Pair<String, GroupStore>? =
        stores.entries.firstOrNull { it.value.secret.tag == tag }?.let { it.key to it.value }

    /** Applies ops received from a peer. Returns the ops that were new (to be forwarded on). */
    suspend fun receive(groupId: String, ops: List<Op>): List<Op> = withContext(dispatcher) {
        val st = stores[groupId] ?: return@withContext emptyList()
        val fresh = st.addRemote(ops)
        if (fresh.isNotEmpty()) recompute(groupId)
        fresh
    }

    // ------------------------------------------------------------------ groups

    fun isNameTaken(groupId: String, name: String, excludeMemberId: String? = null): Boolean {
        val gs = _states.value[groupId] ?: return false
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return false
        return gs.members.any { (id, m) ->
            id != excludeMemberId && m.active && m.name.equals(trimmed, ignoreCase = true)
        }
    }

    fun createGroup(groupName: String, myName: String) {
        scope.launch {
            val secret = GroupSecret.generate()
            val me = newId()
            val name = myName.trim().ifBlank { "Admin" }
            val g = PersistedGroup(secret.code, me, groupName.trim(), claimedMemberIds = listOf(me))
            setMeta { it.copy(myName = name, groups = it.groups + g, active = secret.groupId) }
            val st = openStore(g) ?: return@launch
            val month = currentMonth()
            val entries = ArrayList<Pair<String, String?>>()
            entries += Keys.member(me) to AppJson.encodeToString(Member(name, ROLE_ADMIN, isCreator = true))
            entries += Keys.CFG to AppJson.encodeToString(Config(groupName.trim()))
            for ((id, label) in DEFAULT_FEES) entries += Keys.fee(month, id) to AppJson.encodeToString(Fee(label, 0))
            val ops = st.createOps(me, entries)
            recompute(secret.groupId)
            opSink?.invoke(secret.groupId, ops)
        }
    }

    /** @return false if the code is not valid. */
    fun joinGroup(code: String, myName: String): Boolean {
        val secret = GroupSecret.fromCode(code) ?: return false
        scope.launch {
            if (_meta.value.groups.any { groupIdOf(it) == secret.groupId }) {
                setMeta { it.copy(active = secret.groupId) }
                return@launch
            }
            val me = newId()
            val name = myName.trim().ifBlank { "Member" }
            val g = PersistedGroup(secret.code, me, "", claimedMemberIds = listOf(me))
            setMeta { it.copy(myName = name, groups = it.groups + g, active = secret.groupId) }
            val st = openStore(g)
            if (st != null) {
                val ops = st.createOps(me, listOf(Keys.member(me) to AppJson.encodeToString(Member(name, status = STATUS_PENDING))))
                recompute(secret.groupId)
                opSink?.invoke(secret.groupId, ops)
            }
        }
        return true
    }

    /** Finish joining: I am an existing member (e.g. after reinstalling the app or switching user account). */
    fun claimMember(groupId: String, memberId: String) {
        scope.launch {
            setGroup(groupId) { g ->
                val claimed = (g.claimedMemberIds + memberId).distinct()
                g.copy(memberId = memberId, claimedMemberIds = claimed)
            }
            markNoticesSeen(groupId)
            recompute(groupId)
        }
    }

    /** Switch active member profile on this device. */
    fun switchMemberAccount(groupId: String, memberId: String) {
        scope.launch {
            setGroup(groupId) { g ->
                val claimed = (g.claimedMemberIds + memberId).distinct()
                g.copy(memberId = memberId, claimedMemberIds = claimed)
            }
            recompute(groupId)
        }
    }

    /** Disconnect active profile on this device so another profile can be added. */
    fun addAnotherMemberProfile(groupId: String) {
        scope.launch {
            setGroup(groupId) { g -> g.copy(memberId = null) }
            recompute(groupId)
        }
    }

    /** Finish joining as a brand new member. Returns false if name is taken. */
    fun joinAsNew(groupId: String, name: String): Boolean {
        val trimmed = name.trim()
        if (isNameTaken(groupId, trimmed)) return false
        scope.launch {
            val st = stores[groupId] ?: return@launch
            val me = newId()
            setMeta { it.copy(myName = trimmed) }
            setGroup(groupId) { g ->
                val claimed = (g.claimedMemberIds + me).distinct()
                g.copy(memberId = me, claimedMemberIds = claimed)
            }
            markNoticesSeen(groupId)
            val ops = st.createOps(me, listOf(Keys.member(me) to AppJson.encodeToString(Member(trimmed, status = STATUS_PENDING))))
            recompute(groupId)
            opSink?.invoke(groupId, ops)
        }
        return true
    }

    fun setActive(groupId: String) { scope.launch { setMeta { it.copy(active = groupId) } } }

    fun leaveGroup(groupId: String) {
        scope.launch {
            stores.remove(groupId)?.delete()
            _states.update { it - groupId }
            setMeta { m ->
                val rest = m.groups.filter { groupIdOf(it) != groupId }
                m.copy(groups = rest, active = if (m.active == groupId) rest.firstOrNull()?.let { groupIdOf(it) } else m.active)
            }
        }
    }

    /** Deletes group permanently from device. Only Primary Admin (creator) can delete group. */
    fun deleteGroup(groupId: String): Boolean {
        val gs = _states.value[groupId]
        if (gs != null && !gs.isCreator) return false
        leaveGroup(groupId)
        return true
    }

    // ------------------------------------------------------------------ settings

    fun setRelayUrl(url: String) { scope.launch { setMeta { it.copy(relayUrl = url.trim()) } } }
    fun setBackground(on: Boolean) { scope.launch { setMeta { it.copy(background = on) } } }

    fun setMyName(groupId: String?, name: String): Boolean {
        val n = name.trim()
        if (n.isEmpty()) return false
        if (groupId != null && isNameTaken(groupId, n, excludeMemberId = _states.value[groupId]?.myId)) {
            return false
        }
        scope.launch {
            setMeta { it.copy(myName = n) }
            val gs = groupId?.let { _states.value[it] } ?: return@launch
            val me = gs.myId ?: return@launch
            val cur = gs.members[me] ?: return@launch
            commit(groupId, listOf(Keys.member(me) to AppJson.encodeToString(cur.copy(name = n))))
        }
        return true
    }

    // ------------------------------------------------------------------ data changes (all go through commit)

    fun setConfig(g: String, c: Config) = put(g, Keys.CFG, c)
    fun setMember(g: String, id: String, m: Member): Boolean {
        if (isNameTaken(g, m.name, excludeMemberId = id)) return false
        put(g, Keys.member(id), m)
        return true
    }

    fun approveMember(g: String, id: String) {
        val gs = _states.value[g] ?: return
        val m = gs.members[id] ?: return
        setMember(g, id, m.copy(status = STATUS_APPROVED, active = true))
    }

    fun rejectMember(g: String, id: String) {
        val gs = _states.value[g] ?: return
        val m = gs.members[id] ?: return
        setMember(g, id, m.copy(status = STATUS_REJECTED, active = false))
    }

    fun promoteToAdmin(g: String, id: String) {
        val gs = _states.value[g] ?: return
        val m = gs.members[id] ?: return
        setMember(g, id, m.copy(role = ROLE_ADMIN, status = STATUS_APPROVED))
    }

    fun demoteFromAdmin(g: String, id: String) {
        val gs = _states.value[g] ?: return
        val m = gs.members[id] ?: return
        setMember(g, id, m.copy(role = ROLE_MEMBER))
    }

    fun removeMember(g: String, id: String) {
        val gs = _states.value[g] ?: return
        val m = gs.members[id] ?: return
        setMember(g, id, m.copy(active = false))
    }

    fun putCustomFee(g: String, month: String, feeId: String, name: String, amount: Long, customAmounts: Map<String, Long>) {
        putFee(g, month, feeId, Fee(name, amount, customAmounts))
    }
    fun setMeal(g: String, memberId: String, date: String, m: Meal) =
        if (m.total == 0) delete(g, Keys.meal(memberId, date)) else put(g, Keys.meal(memberId, date), m)
    fun putExpense(g: String, id: String, e: Expense) = put(g, Keys.expense(id), e)
    fun deleteExpense(g: String, id: String) = delete(g, Keys.expense(id))
    fun putFee(g: String, month: String, feeId: String, f: Fee) = put(g, Keys.fee(month, feeId), f)
    fun deleteFee(g: String, month: String, feeId: String) = delete(g, Keys.fee(month, feeId))
    fun postNotice(g: String, id: String, n: Notice) = put(g, Keys.notice(id), n)
    fun deleteNotice(g: String, id: String) = delete(g, Keys.notice(id))
    fun putDeposit(g: String, id: String, d: Deposit) = put(g, Keys.deposit(id), d)
    fun deleteDeposit(g: String, id: String) = delete(g, Keys.deposit(id))

    /**
     * Makes sure [month] has its fixed costs. Copies the latest earlier month (names and amounts) using
     * the same fee ids, so if two admins do it at the same time they write the identical keys and nothing
     * is duplicated. Does nothing for non-admins or when the month already has fees.
     */
    fun ensureMonth(g: String, month: String) {
        scope.launch {
            val gs = _states.value[g] ?: return@launch
            if (!gs.isAdmin || gs.fees[month]?.isNotEmpty() == true) return@launch
            val prev = gs.fees.filterValues { it.isNotEmpty() }.keys.filter { it < month }.maxOrNull() ?: return@launch
            val entries = gs.fees.getValue(prev).map { (id, f) ->
                Keys.fee(month, id) to AppJson.encodeToString(f)
            }
            commit(g, entries)
        }
    }

    private inline fun <reified T> put(g: String, key: String, v: T) {
        scope.launch { commit(g, listOf(key to AppJson.encodeToString(v))) }
    }

    private fun delete(g: String, key: String) {
        scope.launch { commit(g, listOf(key to null)) }
    }

    /** Must run on the store thread. */
    private fun commit(g: String, entries: List<Pair<String, String?>>) {
        val st = stores[g] ?: return
        val actor = _meta.value.groups.firstOrNull { groupIdOf(it) == g }?.memberId ?: return
        val ops = st.createOps(actor, entries)
        recompute(g)
        opSink?.invoke(g, ops)
    }

    // ------------------------------------------------------------------ internals

    private fun openStore(g: PersistedGroup): GroupStore? {
        val secret = GroupSecret.fromCode(g.code) ?: return null
        val st = GroupStore(secret, File(File(root, "groups"), secret.groupId), _meta.value.deviceId)
        st.load()
        stores[secret.groupId] = st
        recompute(secret.groupId)
        return st
    }

    private fun recompute(groupId: String) {
        val st = stores[groupId] ?: return
        val pg = _meta.value.groups.firstOrNull { groupIdOf(it) == groupId }
        val folded = Fold.run(st.index.all(), JsonReader)
        val state = GroupState.build(groupId, st.secret, pg?.memberId, pg?.name.orEmpty(), folded)
        _states.update { it + (groupId to state) }
        // Keep the stored group name fresh for the group list.
        state.config?.name?.let { n -> if (pg != null && pg.name != n) setGroup(groupId) { it.copy(name = n) } }
        // New notice from someone else -> tell the UI/notification layer exactly once.
        val seen = _meta.value.notified.toHashSet()
        val newKeys = ArrayList<String>()
        for ((id, n) in state.notices) {
            val key = "$groupId:$id"
            if (key in seen) continue
            newKeys += key
            val mine = n.author == state.myId
            val fresh = System.currentTimeMillis() - n.at < 7L * 24 * 3600 * 1000
            if (state.myId != null && !mine && fresh) _events.tryEmit(NoticeEvent(groupId, state.name, n, id))
        }
        if (newKeys.isNotEmpty()) setMeta { it.copy(notified = (it.notified + newKeys).takeLast(400)) }
    }

    private fun markNoticesSeen(groupId: String) {
        val gs = _states.value[groupId] ?: return
        val keys = gs.notices.keys.map { "$groupId:$it" }
        setMeta { it.copy(notified = (it.notified + keys).distinct().takeLast(400)) }
    }

    private fun setGroup(groupId: String, f: (PersistedGroup) -> PersistedGroup) {
        setMeta { m -> m.copy(groups = m.groups.map { if (groupIdOf(it) == groupId) f(it) else it }) }
    }

    private fun setMeta(f: (PersistedMeta) -> PersistedMeta) {
        _meta.update(f)
        saveMeta()
    }

    private fun saveMeta() {
        runCatching {
            val tmp = File(root, "meta.json.tmp")
            tmp.writeText(AppJson.encodeToString(_meta.value))
            if (!tmp.renameTo(metaFile)) { metaFile.delete(); tmp.renameTo(metaFile) }
        }
    }

    companion object {
        fun groupIdOf(g: PersistedGroup): String = GroupSecret.fromCode(g.code)?.groupId ?: ""
        fun newId(): String = UUID.randomUUID().toString().replace("-", "").take(12)
        private val rng = SecureRandom()
        fun randomId(bytes: Int): String = ByteArray(bytes).also { rng.nextBytes(it) }.joinToString("") { "%02x".format(it) }
        fun today(): String = LocalDate.now().toString()
    }
}
