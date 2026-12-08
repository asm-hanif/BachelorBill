package phone

import android.content.Context
import com.asmhanif.bachelorbill.core.*
import com.asmhanif.bachelorbill.data.*
import com.asmhanif.bachelorbill.sync.SyncEngine
import com.asmhanif.bachelorbill.ui.RootScreen
import com.asmhanif.bachelorbill.ui.rootScreen
import fake.Cloud
import fake.PhoneApi
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.io.File

/** One phone = one app process: the real Repository + SyncEngine + FirebaseTransport, with the same wiring as BillApp/AppRoot. */
class Phone(private val devId: String, private val dir: File) : PhoneApi {
    private val ctx = Context(dir, devId)
    private lateinit var repo: Repository
    private lateinit var sync: SyncEngine
    private val log = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val d get() = Cloud.dev(devId)

    init { shim.Ctx.devId = devId; boot() }

    private fun boot() {
        repo = Repository(ctx)
        sync = SyncEngine(ctx, repo)
        scope.launch { repo.events.collect { log.add(it::class.simpleName + ":" + it.groupName) } }
        runBlocking { withTimeout(5000) { repo.ready.first { it } } }
        sync.start() // MainActivity.onStart
    }

    private fun waitFor(what: String, ms: Long = 5000, c: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (c()) return; Thread.sleep(15) }
        throw AssertionError("timeout: $what")
    }

    override fun login(uid: String, displayName: String) {
        Cloud.setAuth(d, uid, displayName)
        repo.adoptUser(uid) // AppRoot: LaunchedEffect(uid)
        waitFor("adopt $uid") { repo.meta.value.ownerUid == uid }
    }

    override fun logout(waitForDelivery: Boolean) {
        if (waitForDelivery) { // AuthManager.signOutSafely(): waitForPendingWrites with a 6 s limit
            val end = System.currentTimeMillis() + 6000
            while (d.online && Cloud.pendingCount(d, d.uid) > 0 && System.currentTimeMillis() < end) Thread.sleep(10)
        }
        Cloud.setAuth(d, null)
        Thread.sleep(50)
    }

    override fun setOnline(on: Boolean) { Cloud.setOnline(d, on); Thread.sleep(50) }

    private fun active(): GroupState? = repo.meta.value.active?.let { repo.states.value[it] }

    override fun screen(): String {
        val uid = d.uid ?: return "Auth"
        val meta = repo.meta.value
        return rootScreen(repo.ready.value, meta.ownerUid == uid, meta, false, active()).name
    }

    override fun createGroup(group: String, me: String) {
        val before = repo.meta.value.groups.size
        repo.createGroup(group, me)
        waitFor("group created") { repo.meta.value.groups.size == before + 1 && active()?.synced == true }
    }

    override fun joinGroup(code: String, me: String): Boolean {
        val before = repo.meta.value.groups.size
        val ok = repo.joinGroup(code, me)
        if (ok) waitFor("joined locally") { repo.meta.value.groups.size == before + 1 || repo.meta.value.groups.isNotEmpty() }
        Thread.sleep(80)
        return ok
    }

    override fun activeCode(): String? = active()?.secret?.code
    override fun pendingRequests(): List<String> = active()?.pendingMembers?.values?.map { it.name } ?: emptyList()

    private fun idOf(name: String): String = active()!!.members.entries.first { it.value.name == name && it.value.status != STATUS_APPROVED }.key
    override fun approve(name: String) { repo.approveMember(active()!!.groupId, idOf(name)); Thread.sleep(50) }
    override fun reject(name: String) { repo.rejectMember(active()!!.groupId, idOf(name)); Thread.sleep(50) }

    override fun members(): List<String> = active()?.members?.values?.map { "${it.name}:${it.status}:${if (it.active) "on" else "off"}:${it.role}" }?.sorted() ?: emptyList()
    override fun groupNames(): List<String> = repo.meta.value.groups.map { repo.states.value[Repository.groupIdOf(it)]?.name?.takeIf { n -> n != "Group" } ?: it.name.ifBlank { "?" } }
    override fun setActiveByName(name: String) {
        val g = repo.states.value.values.first { it.name == name }
        repo.setActive(g.groupId); waitFor("active") { repo.meta.value.active == g.groupId }
    }
    override fun cloudInfo(): String {
        val gs = active() ?: return "no group"
        return sync.status.value.groups[gs.groupId]?.toString() ?: "no info"
    }
    override fun leave() { repo.leaveGroup(active()!!.groupId); Thread.sleep(100) }
    override fun events(): List<String> = log.toList()

    override fun restartApp() {
        sync.stop()
        Thread.sleep(100)
        scope.coroutineContext.cancelChildren()
        boot()
        // the activity re-checks the account like AppRoot does
        d.uid?.let { uid -> repo.adoptUser(uid); waitFor("adopt after restart") { repo.meta.value.ownerUid == uid } }
    }

    override fun addMeal(b: Int, l: Int, d: Int) {
        val gs = active()!!
        repo.setMeal(gs.groupId, gs.myId!!, "2026-12-01", Meal(b, l, d)); Thread.sleep(50)
    }
    override fun myMealTotal(): Int { val gs = active()!!; return gs.mealOn(gs.myId!!, "2026-12-01").total }
    override fun postNotice(title: String) { val gs = active()!!; repo.postNotice(gs.groupId, Repository.newId(), Notice(title, "body", System.currentTimeMillis(), gs.myId!!)); Thread.sleep(50) }
    override fun notices(): List<String> = active()?.notices?.values?.map { it.title } ?: emptyList()
    override fun syncError(): String? = sync.status.value.error
    override fun resendRequest(name: String): String? = repo.requestToJoin(active()!!.groupId, name).also { Thread.sleep(80) }
    override fun isSynced(): Boolean = active()?.synced == true
    override fun close() { sync.stop(); scope.cancel() }
}
