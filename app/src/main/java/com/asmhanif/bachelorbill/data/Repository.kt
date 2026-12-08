package com.asmhanif.bachelorbill.data

import android.content.Context
import com.asmhanif.bachelorbill.auth.AuthManager
import com.asmhanif.bachelorbill.core.*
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
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.SecureRandom
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** Something the user should be told about, even when the app is not on screen. */
sealed class AppEvent {
    abstract val groupId: String
    abstract val groupName: String

    data class NoticePosted(override val groupId: String, override val groupName: String, val notice: Notice, val id: String) : AppEvent()
    data class JoinRequest(override val groupId: String, override val groupName: String, val memberId: String, val memberName: String) : AppEvent()
    data class Decision(override val groupId: String, override val groupName: String, val approved: Boolean) : AppEvent()
}

/**
 * Single source of truth. Everything lives in files inside the app's private storage and is mirrored to
 * Firebase by the sync engine. All writes run on one background thread, so ops are numbered and stored in
 * order and the UI thread is never blocked by disk work.
 */
class Repository(
    context: Context,
    private val uidProvider: () -> String? = { AuthManager.uid },
) {
    private val base = context.filesDir
    private val root = File(base, "bb2").also { it.mkdirs() }

    /** Every account has its own folder, so logging in as somebody else never deletes anything of the previous account. */
    private val accounts = File(root, "acct").also { it.mkdirs() }
    private val lastUidFile = File(root, "last_uid")
    @Volatile private var dir: File = File(accounts, "none")
    private val metaFile: File get() = File(dir, "meta.json")
    private val groupsDir: File get() = File(dir, "groups")
    private val exec = Executors.newSingleThreadExecutor { Thread(it, "bb-store").apply { priority = Thread.NORM_PRIORITY } }
    private val dispatcher = exec.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    private val _meta = MutableStateFlow(PersistedMeta())
    val meta: StateFlow<PersistedMeta> = _meta.asStateFlow()

    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    private val _states = MutableStateFlow<Map<String, GroupState>>(emptyMap())
    val states: StateFlow<Map<String, GroupState>> = _states.asStateFlow()

    private val _events = MutableSharedFlow<AppEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<AppEvent> = _events.asSharedFlow()

    private val stores = ConcurrentHashMap<String, GroupStore>()

    /** Set by the sync engine; called after every local change so it can be uploaded at once. */
    @Volatile var opSink: ((groupId: String, ops: List<Op>) -> Unit)? = null

    /** Set by the sync engine; called when this phone drops a group so it is also removed from the account's cloud list. */
    @Volatile var groupRemovedSink: ((groupId: String) -> Unit)? = null

    init {
        scope.launch {
            File(base, "bb").takeIf { it.exists() }?.deleteRecursively() // data of the old, insecure format
            migrateLegacy()
            val last = runCatching { lastUidFile.readText().trim() }.getOrDefault("")
            loadAccount(last)
            _ready.value = true
        }
    }

    /** Older versions kept a single account's data directly in bb2/: move it into that account's folder. */
    private fun migrateLegacy() {
        val oldMeta = File(root, "meta.json")
        if (!oldMeta.exists()) return
        runCatching {
            val owner = runCatching { AppJson.decodeFromString<PersistedMeta>(oldMeta.readText()).ownerUid }.getOrDefault("")
            val target = File(accounts, owner.ifBlank { "legacy" })
            if (!target.exists()) {
                target.mkdirs()
                oldMeta.copyTo(File(target, "meta.json"), overwrite = true)
                File(root, "groups").takeIf { it.exists() }?.copyRecursively(File(target, "groups"), overwrite = true)
                if (owner.isNotBlank() && !lastUidFile.exists()) lastUidFile.writeText(owner)
            }
            oldMeta.delete()
            File(root, "groups").deleteRecursively()
        }
    }

    /** Loads the data of [uid] (blank = nobody). Must run on the store thread. */
    private fun loadAccount(uid: String) {
        stores.clear()
        _states.value = emptyMap()
        dir = File(accounts, uid.ifBlank { "none" }).also { it.mkdirs() }
        var m = runCatching { AppJson.decodeFromString<PersistedMeta>(metaFile.readText()) }.getOrDefault(PersistedMeta())
        m = m.copy(
            ownerUid = uid,
            groups = m.groups
                .filter { GroupSecret.fromCode(it.code) != null }
                .map { if (it.origin.isBlank()) it.copy(origin = randomId(6)) else it },
        )
        _meta.value = m
        for (g in m.groups) openStore(g)
        val first = m.groups.firstOrNull()?.let { groupIdOf(it) }
        if (m.active == null || m.groups.none { groupIdOf(it) == m.active }) setMeta { it.copy(active = first) } else saveMeta()
    }

    // ------------------------------------------------------------------ lookups used by sync

    fun secrets(): List<GroupSecret> = stores.values.map { it.secret }

    /** The account whose data is on this phone (blank until [adoptUser] has run). */
    fun ownerUid(): String = _meta.value.ownerUid
    fun store(groupId: String): GroupStore? = stores[groupId]

    /** Applies ops downloaded from the cloud. Returns the ops that were new. */
    suspend fun receive(groupId: String, ops: List<Op>): List<Op> = withContext(dispatcher) {
        val st = stores[groupId] ?: return@withContext emptyList()
        val fresh = st.addRemote(ops)
        if (fresh.isNotEmpty()) recompute(groupId)
        fresh
    }

    // ------------------------------------------------------------------ account

    /**
     * Called after login: makes this account's own data the one that is loaded. Nothing of any account is ever deleted
     * here, so changes that have not reached the cloud yet are still there (and are uploaded) when that account logs in again.
     */
    fun adoptUser(uid: String) {
        scope.launch {
            if (_meta.value.ownerUid == uid) return@launch
            val legacy = File(accounts, "legacy")
            if (legacy.exists() && !File(accounts, uid).exists()) legacy.renameTo(File(accounts, uid)) // data of unknown owner: first account to log in
            loadAccount(uid)
            runCatching { lastUidFile.writeText(uid) }
        }
    }

    /** The signed-in account's Firebase UID. */
    private fun myUid(): String? = uidProvider()

    // ------------------------------------------------------------------ groups

    /** Names must be unique among the approved, active members (a pending request may carry any name). */
    fun isNameTaken(groupId: String, name: String, excludeMemberId: String? = null): Boolean {
        val gs = _states.value[groupId] ?: return false
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return false
        return gs.members.any { (id, m) ->
            id != excludeMemberId && m.active && m.status == STATUS_APPROVED && m.name.trim().equals(trimmed, ignoreCase = true)
        }
    }

    fun createGroup(groupName: String, myName: String) {
        val uid = myUid() ?: return
        scope.launch {
            val secret = GroupSecret.generate()
            val me = newId()
            val name = myName.trim().ifBlank { "Admin" }
            val g = PersistedGroup(secret.code, me, groupName.trim(), randomId(6), name)
            setMeta { it.copy(groups = it.groups + g, active = secret.groupId) }
            val st = openStore(g) ?: return@launch
            val month = currentMonth()
            val entries = ArrayList<Pair<String, String?>>()
            entries += Keys.member(me) to AppJson.encodeToString(Member(name, ROLE_ADMIN, isCreator = true, uid = uid))
            entries += Keys.CFG to AppJson.encodeToString(Config(groupName.trim()))
            for ((id, label) in DEFAULT_FEES) entries += Keys.fee(month, id) to AppJson.encodeToString(Fee(label, 0))
            val ops = st.createOps(me, uid, entries)
            recompute(secret.groupId)
            opSink?.invoke(secret.groupId, ops)
        }
    }

    /**
     * Adds the group to this phone and sends the join request at once: the request is an op in the local log that
     * is uploaded immediately (Firestore keeps it on disk and delivers it as soon as there is internet), so the
     * person does not have to wait for anything, and may even log out right away. Admins get it in real time.
     * @return false if the code is not valid.
     */
    fun joinGroup(code: String, myName: String): Boolean {
        val secret = GroupSecret.fromCode(code) ?: return false
        scope.launch { addGroup(secret, myName, sendRequest = true) }
        return true
    }

    /**
     * Re-adds a group the account already belongs to (after a log-out as another account, a reinstall or on a new
     * phone). Sends nothing: once the group's data arrives the phone finds this account's own member entry.
     */
    fun restoreGroup(code: String) {
        val secret = GroupSecret.fromCode(code) ?: return
        scope.launch { addGroup(secret, "", sendRequest = false) }
    }

    /** Must run on the store thread. */
    private fun addGroup(secret: GroupSecret, myName: String, sendRequest: Boolean) {
        val groupId = secret.groupId
        if (_meta.value.groups.any { groupIdOf(it) == groupId }) {
            if (sendRequest) setMeta { it.copy(active = groupId) }
            return
        }
        val uid = myUid()
        val name = myName.trim().ifBlank { AuthManager.getDisplayName() }
        val me = if (sendRequest && uid != null) newId() else null
        val g = PersistedGroup(secret.code, me, "", randomId(6), joinName = name)
        setMeta { m ->
            val keepActive = !sendRequest && m.active != null && m.groups.any { groupIdOf(it) == m.active }
            m.copy(groups = m.groups + g, active = if (keepActive) m.active else groupId)
        }
        val st = openStore(g) ?: return
        if (me != null && uid != null) {
            val ops = st.createOps(me, uid, listOf(Keys.member(me) to AppJson.encodeToString(Member(name, status = STATUS_PENDING, uid = uid))))
            recompute(groupId)
            opSink?.invoke(groupId, ops)
        }
    }

    /** Sends a (new) join request for a group that is already on this phone. @return an error message, or null. */
    fun requestToJoin(groupId: String, name: String): String? {
        val uid = myUid() ?: return "Please log in again."
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return "Please enter your name."
        if (_states.value[groupId] == null) return "Group is not loaded yet."
        scope.launch {
            val st = stores[groupId] ?: return@launch
            val existingId = _states.value[groupId]?.members?.entries?.firstOrNull { it.value.uid == uid }?.key
            if (existingId != null) {
                setGroup(groupId) { it.copy(memberId = existingId) }
                recompute(groupId)
                return@launch
            }
            val me = newId()
            setGroup(groupId) { it.copy(memberId = me, joinName = trimmed) }
            val ops = st.createOps(me, uid, listOf(Keys.member(me) to AppJson.encodeToString(Member(trimmed, status = STATUS_PENDING, uid = uid))))
            recompute(groupId)
            opSink?.invoke(groupId, ops)
        }
        return null
    }

    fun setActive(groupId: String) { scope.launch { setMeta { it.copy(active = groupId) } } }

    /**
     * Leaves the group on this phone. Members and pending requests are also switched off in the group
     * (so the admin no longer sees them); the creator just removes the group from this phone.
     */
    fun leaveGroup(groupId: String) {
        scope.launch {
            val gs = _states.value[groupId]
            val me = gs?.me
            val id = gs?.myId
            if (me != null && id != null && me.active && !me.isCreator) {
                commit(groupId, listOf(Keys.member(id) to AppJson.encodeToString(me.copy(active = false))))
            }
            stores.remove(groupId)?.delete()
            _states.update { it - groupId }
            groupRemovedSink?.invoke(groupId)
            setMeta { m ->
                val rest = m.groups.filter { groupIdOf(it) != groupId }
                m.copy(groups = rest, active = if (m.active == groupId) rest.firstOrNull()?.let { groupIdOf(it) } else m.active)
            }
        }
    }

    // ------------------------------------------------------------------ settings

    fun setBackground(on: Boolean) { scope.launch { setMeta { it.copy(background = on) } } }

    /** @return an error message, or null on success. */
    fun setMyName(groupId: String, name: String): String? {
        val n = name.trim()
        if (n.isEmpty()) return "Name can't be empty."
        val gs = _states.value[groupId] ?: return "Group is not loaded."
        val me = gs.me ?: return "You are not a member of this group yet."
        val myId = gs.myId ?: return "You are not a member of this group yet."
        if (isNameTaken(groupId, n, excludeMemberId = myId)) return "A member named '$n' already exists in this group. Names must be unique."
        scope.launch { commit(groupId, listOf(Keys.member(myId) to AppJson.encodeToString(me.copy(name = n)))) }
        return null
    }

    // ------------------------------------------------------------------ data changes (all go through commit)

    fun setConfig(g: String, c: Config) = put(g, Keys.CFG, c)

    /** @return false if the name is already used by someone else. */
    fun setMember(g: String, id: String, m: Member): Boolean {
        if (m.active && m.status != STATUS_REJECTED && isNameTaken(g, m.name, excludeMemberId = id)) return false
        put(g, Keys.member(id), m)
        return true
    }

    fun approveMember(g: String, id: String) {
        val m = _states.value[g]?.members?.get(id) ?: return
        var name = m.name
        var n = 2
        while (isNameTaken(g, name, excludeMemberId = id)) { name = "${m.name} ($n)"; n++ }
        put(g, Keys.member(id), m.copy(name = name, status = STATUS_APPROVED, active = true))
    }

    fun rejectMember(g: String, id: String) {
        removeMember(g, id)
    }

    fun removeMember(groupId: String, memberId: String) {
        val gs = _states.value[groupId] ?: return
        val m = gs.members[memberId] ?: return
        if (m.isCreator) return
        scope.launch {
            val entries = ArrayList<Pair<String, String?>>()
            entries += Keys.member(memberId) to AppJson.encodeToString(m.copy(active = false, status = STATUS_REJECTED))
            val memberMeals = gs.meals[memberId]
            if (memberMeals != null) {
                for (date in memberMeals.keys) {
                    entries += Keys.meal(memberId, date) to null
                }
            }
            for ((depId, dep) in gs.deposits) {
                if (dep.member == memberId) {
                    entries += Keys.deposit(depId) to null
                }
            }
            for ((expId, exp) in gs.expenses) {
                if (exp.by == memberId) {
                    entries += Keys.expense(expId) to AppJson.encodeToString(exp.copy(by = null))
                }
            }
            commit(groupId, entries)
        }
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
    private fun commit(g: String, entries: List<Pair<String, String?>>): Boolean {
        val st = stores[g] ?: return false
        val uid = myUid() ?: return false
        val actor = group(g)?.memberId ?: return false
        val ops = st.createOps(actor, uid, entries)
        recompute(g)
        opSink?.invoke(g, ops)
        return true
    }

    // ------------------------------------------------------------------ internals

    private fun group(groupId: String): PersistedGroup? = _meta.value.groups.firstOrNull { groupIdOf(it) == groupId }

    private fun openStore(g: PersistedGroup): GroupStore? {
        val secret = GroupSecret.fromCode(g.code) ?: return null
        val st = GroupStore(secret, File(groupsDir, secret.groupId), g.origin)
        st.load(myUid())
        stores[secret.groupId] = st
        recompute(secret.groupId)
        return st
    }

    private fun recompute(groupId: String) {
        val st = stores[groupId] ?: return
        val uid = myUid()
        var pg = group(groupId)
        var state = GroupState.build(groupId, st.secret, pg?.memberId, pg?.name.orEmpty(), Fold.run(st.index.all(), JsonReader))

        // Reinstalled the app / lost the member id / my request was recorded earlier: re-attach to my member entry.
        if (uid != null && pg != null && state.synced && state.me == null) {
            val mine = state.members.entries.firstOrNull { it.value.uid == uid }?.key
            if (mine != null && mine != pg.memberId) {
                setGroup(groupId) { it.copy(memberId = mine) }
                pg = group(groupId)
                state = GroupState.build(groupId, st.secret, pg?.memberId, pg?.name.orEmpty(), Fold.run(st.index.all(), JsonReader))
            }
        }

        val prev = _states.value[groupId]
        _states.update { it + (groupId to state) }
        // Keep the stored group name fresh for the group list.
        state.config?.name?.let { n -> if (pg != null && pg.name != n) setGroup(groupId) { it.copy(name = n) } }

        // Tell the notification layer about new things exactly once. Data that merely arrives with the first
        // download of a group (history) is marked as seen without alerting.
        val live = prev?.synced == true
        val seen = _meta.value.notified.toHashSet()
        val newKeys = ArrayList<String>()
        val myId = state.myId
        if (myId != null && state.isApproved) {
            for ((id, n) in state.notices) {
                val key = "$groupId:$id"
                if (key in seen) continue
                newKeys += key
                val fresh = System.currentTimeMillis() - n.at < 7L * 24 * 3600 * 1000
                if (live && n.author != myId && fresh) _events.tryEmit(AppEvent.NoticePosted(groupId, state.name, n, id))
            }
            if (state.isAdmin) {
                for ((id, m) in state.pendingMembers) {
                    if (id == myId) continue
                    val key = "join:$groupId:$id"
                    if (key in seen) continue
                    newKeys += key
                    _events.tryEmit(AppEvent.JoinRequest(groupId, state.name, id, m.name))
                }
            }
        }
        val before = prev?.me?.status
        val after = state.me?.status
        if (before == STATUS_PENDING && (after == STATUS_APPROVED || after == STATUS_REJECTED)) {
            _events.tryEmit(AppEvent.Decision(groupId, state.name, after == STATUS_APPROVED))
        }
        if (newKeys.isNotEmpty()) setMeta { it.copy(notified = (it.notified + newKeys).takeLast(600)) }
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
            val tmp = File(dir, "meta.json.tmp")
            tmp.writeText(AppJson.encodeToString(_meta.value))
            try {
                Files.move(tmp.toPath(), metaFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: Exception) {
                Files.move(tmp.toPath(), metaFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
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
