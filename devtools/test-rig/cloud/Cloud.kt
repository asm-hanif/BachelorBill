package fake

import java.util.TreeMap
import java.util.concurrent.Executors

interface PhoneApi {
    fun login(uid: String, displayName: String)
    fun logout(waitForDelivery: Boolean)
    fun setOnline(on: Boolean)
    fun screen(): String
    fun createGroup(group: String, me: String)
    fun joinGroup(code: String, me: String): Boolean
    fun activeCode(): String?
    fun pendingRequests(): List<String>
    fun approve(name: String)
    fun reject(name: String)
    fun members(): List<String>
    fun groupNames(): List<String>
    fun setActiveByName(name: String)
    fun cloudInfo(): String
    fun leave()
    fun events(): List<String>
    fun restartApp()
    fun addMeal(b: Int, l: Int, d: Int)
    fun myMealTotal(): Int
    fun postNotice(title: String)
    fun notices(): List<String>
    fun syncError(): String?
    fun resendRequest(name: String): String?
    fun isSynced(): Boolean
    fun close()
}

/** In-memory stand-in for Firestore + Firebase Auth, with the same security rules as firestore.rules. */
object Cloud {
    val lock = Any()
    val docs = TreeMap<String, Map<String, Any?>>()
    val devs = HashMap<String, Dev>()
    @Volatile var denyAllWrites = false   // fault injection: rules not published / wrong
    var rejected = ArrayList<String>()

    class Pending(val uid: String?, val path: String, val data: Map<String, Any?>?, val onDone: (String?) -> Unit)
    class Snap(val docs: Map<String, Map<String, Any?>>, val changes: List<Triple<String, String, Map<String, Any?>>>,
               val fromCache: Boolean, val pending: Boolean, val error: String?)
    class Listener(val col: String, val cb: (Snap) -> Unit) { var last: Snap? = null; var dead = false }
    class Dev(val id: String) {
        var online = true
        var uid: String? = null
        var name: String = ""
        val queue = ArrayList<Pending>()
        val listeners = ArrayList<Listener>()
        val cache = TreeMap<String, Map<String, Any?>>()
        val net = ArrayList<(Boolean) -> Unit>()
        val authCbs = ArrayList<(String?) -> Unit>()
        val main = Executors.newSingleThreadExecutor { Thread(it, "main-$id").apply { isDaemon = true } }
    }

    fun dev(id: String): Dev = synchronized(lock) { devs.getOrPut(id) { Dev(id) } }

    // ---- the rules (mirror of firestore.rules)
    private fun allowRead(uid: String?, col: String): Boolean {
        val s = col.split("/")
        return when {
            s.size == 3 && s[0] == "groups_v2" && s[2] == "ops" -> uid != null
            s.size == 3 && s[0] == "users" && s[2] == "user_groups" -> uid != null && uid == s[1]
            else -> false
        }
    }

    private fun allowWrite(uid: String?, path: String, data: Map<String, Any?>?, exists: Boolean): Boolean {
        if (denyAllWrites) return false
        val s = path.split("/")
        if (s.size == 4 && s[0] == "groups_v2" && s[2] == "ops") {
            if (data == null || exists) return false // update, delete: false
            return uid != null && data.keys == setOf("o", "s", "u", "p") && data["u"] == uid &&
                data["o"] is String && data["s"] is Long && data["p"] is String && (data["p"] as String).length < 20000 &&
                s[3].startsWith((data["o"] as String) + "_")
        }
        if (s.size == 4 && s[0] == "users" && s[2] == "user_groups") {
            if (uid == null || uid != s[1]) return false
            if (data == null) return true
            return data.keys == setOf("code", "groupId") && data["code"] is String && data["groupId"] is String && data["groupId"] == s[3]
        }
        return false
    }

    private fun children(map: Map<String, Map<String, Any?>>, col: String): Map<String, Map<String, Any?>> =
        map.filterKeys { it.startsWith("$col/") && !it.substring(col.length + 1).contains('/') }
            .mapKeys { it.key.substring(col.length + 1) }

    private fun compute(d: Dev, l: Listener): Snap {
        if (!allowRead(d.uid, l.col)) return Snap(emptyMap(), emptyList(), false, false, "PERMISSION_DENIED")
        val base: MutableMap<String, Map<String, Any?>> = if (d.online) {
            val server = children(docs, l.col)
            // remember what this phone has seen (its local cache)
            d.cache.keys.removeAll { it.startsWith(l.col + "/") && !it.substring(l.col.length + 1).contains('/') }
            for ((id, v) in server) d.cache[l.col + "/" + id] = v
            server.toMutableMap()
        } else children(d.cache, l.col).toMutableMap()
        var pend = false
        for (p in d.queue) if (p.uid == d.uid && p.path.startsWith(l.col + "/") && !p.path.substring(l.col.length + 1).contains('/')) {
            val id = p.path.substring(l.col.length + 1)
            if (p.data == null) base.remove(id) else base[id] = p.data
            pend = true
        }
        return Snap(base, emptyList(), !d.online, pend, null)
    }

    /** Re-evaluates every listener and delivers (on the phone's main thread) whatever changed. Caller holds the lock. */
    private fun pump() {
        for (d in devs.values) for (l in d.listeners.toList()) {
            if (l.dead) continue
            val s = compute(d, l)
            val last = l.last
            if (s.error != null) {
                l.dead = true; d.listeners.remove(l)
                d.main.execute { l.cb(s) }
                continue
            }
            if (last != null && last.docs == s.docs && last.fromCache == s.fromCache && last.pending == s.pending) continue
            val ch = ArrayList<Triple<String, String, Map<String, Any?>>>()
            val old = last?.docs ?: emptyMap()
            for ((id, v) in s.docs) { if (id !in old) ch.add(Triple("ADDED", id, v)) else if (old[id] != v) ch.add(Triple("MODIFIED", id, v)) }
            for ((id, v) in old) if (id !in s.docs) ch.add(Triple("REMOVED", id, v))
            val out = Snap(s.docs, ch, s.fromCache, s.pending, null)
            l.last = out
            d.main.execute { l.cb(out) }
        }
    }

    private fun flush(d: Dev) {
        if (!d.online) return
        val it = d.queue.iterator()
        while (it.hasNext()) {
            val p = it.next()
            if (p.uid != d.uid) continue
            it.remove()
            val ok = allowWrite(p.uid, p.path, p.data, docs.containsKey(p.path))
            if (!ok) { rejected.add("${d.id} ${p.uid} ${p.path}"); d.main.execute { p.onDone("PERMISSION_DENIED") }; continue }
            if (p.data == null) docs.remove(p.path) else docs[p.path] = p.data
            d.main.execute { p.onDone(null) }
        }
    }

    fun write(d: Dev, path: String, data: Map<String, Any?>?, onDone: (String?) -> Unit) = synchronized(lock) {
        d.queue.add(Pending(d.uid, path, data, onDone)); flush(d); pump()
    }

    fun listen(d: Dev, col: String, cb: (Snap) -> Unit): () -> Unit = synchronized(lock) {
        val l = Listener(col, cb); d.listeners.add(l); pump()
        return { synchronized(lock) { l.dead = true; d.listeners.remove(l) } }
    }

    fun setAuth(d: Dev, uid: String?, name: String = "") = synchronized(lock) {
        d.uid = uid; d.name = name
        for (cb in d.authCbs.toList()) d.main.execute { cb(uid) }
        flush(d); pump()
    }

    fun setOnline(d: Dev, on: Boolean) = synchronized(lock) {
        d.online = on
        for (cb in d.net.toList()) d.main.execute { cb(on) }
        flush(d); pump()
    }

    fun pendingCount(d: Dev, uid: String?) = synchronized(lock) { d.queue.count { it.uid == uid } }
    fun serverDocs(prefix: String) = synchronized(lock) { docs.keys.count { it.startsWith(prefix) } }
    fun reset() = synchronized(lock) { docs.clear(); devs.values.forEach { it.main.shutdownNow() }; devs.clear(); rejected.clear(); denyAllWrites = false }
}
