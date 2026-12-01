package com.asmhanif.bachelorbill.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import com.asmhanif.bachelorbill.auth.AuthManager
import com.asmhanif.bachelorbill.core.GroupSecret
import com.asmhanif.bachelorbill.core.Op
import com.asmhanif.bachelorbill.data.AppJson
import com.asmhanif.bachelorbill.data.Repository
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

/** Receives what the transport knows about the cloud connection. */
interface SyncListener {
    /** [connected]: a live answer from the server was received; [error]: a message for the user, or null. */
    fun onState(connected: Boolean, error: String?)
    /** Data was exchanged with the server. */
    fun onActivity()
}

/**
 * Cloud sync over Firebase Firestore. Every group has a collection `groups_v2/{groupId}/ops` where each op is
 * one create-only document {o, s, u, p}: origin, sequence, writer uid (enforced by firestore.rules) and p = the
 * op sealed with the group's AES key. Only people who know the join code can read or forge the payload.
 *
 *  - one live listener per group, always attached for every group on this phone
 *  - listeners are re-created when groups change, when the account changes, and after errors (with back-off)
 *  - ops that exist locally but not in the cloud (e.g. uploaded while rules were wrong) are re-uploaded
 */
class FirebaseTransport(
    private val ctx: Context,
    private val repo: Repository,
    private val listener: SyncListener,
) {
    private class Reg { var registration: ListenerRegistration? = null; var uploadedMissing = false }

    private val db by lazy { FirebaseFirestore.getInstance() }
    private val auth: FirebaseAuth get() = FirebaseAuth.getInstance()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val cm get() = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val lock = Any()
    private val regs = HashMap<String, Reg>()
    private val serverOk = HashMap<String, Boolean>()
    private val failures = HashMap<String, Int>()
    private val uploaded = HashSet<String>()
    private var running = false
    private var networkUp = true
    private var lastError: String? = null
    private var currentUid: String? = null

    private val authListener = FirebaseAuth.AuthStateListener { a ->
        synchronized(lock) {
            if (!running) return@AuthStateListener
            val uid = a.currentUser?.uid
            if (uid != currentUid) {
                currentUid = uid
                lastError = null
                detachAll()
            }
            reconcile()
        }
    }

    private val netCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { synchronized(lock) { networkUp = true; publish() } }
        override fun onLost(network: Network) { synchronized(lock) { networkUp = isNetworkOnline(); publish() } }
    }

    private fun isNetworkOnline(): Boolean = try {
        val net = cm.activeNetwork
        val caps = net?.let { cm.getNetworkCapabilities(it) }
        caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    } catch (_: Exception) {
        true
    }

    fun start() {
        synchronized(lock) {
            if (running) return
            running = true
            networkUp = isNetworkOnline()
            currentUid = AuthManager.uid
            runCatching { cm.registerDefaultNetworkCallback(netCallback) }
            auth.addAuthStateListener(authListener) // calls reconcile() right away
            reconcile()
        }
    }

    fun stop() {
        synchronized(lock) {
            if (!running) return
            running = false
            runCatching { cm.unregisterNetworkCallback(netCallback) }
            auth.removeAuthStateListener(authListener)
            detachAll()
            listener.onState(false, null)
        }
    }

    /** Re-reads the list of groups: attaches listeners for new groups and drops the ones that are gone. */
    fun refresh() {
        synchronized(lock) { if (running) reconcile() }
    }

    /** Drops every listener and attaches fresh ones (manual "retry"). */
    fun reconnect() {
        synchronized(lock) {
            if (!running) return
            lastError = null
            failures.clear()
            detachAll()
            reconcile()
        }
    }

    // ------------------------------------------------------------------ listeners

    private fun detachAll() {
        regs.values.forEach { it.registration?.remove() }
        regs.clear()
        serverOk.clear()
    }

    private fun reconcile() {
        if (AuthManager.uid == null) { detachAll(); publish(); return }
        val wanted = repo.secrets().associateBy { it.groupId }
        for (id in regs.keys.toList()) if (id !in wanted) { regs.remove(id)?.registration?.remove(); serverOk.remove(id) }
        for ((id, secret) in wanted) if (id !in regs) attach(id, secret)
        publish()
    }

    private fun col(groupId: String) = db.collection(COLLECTION).document(groupId).collection("ops")

    private fun attach(groupId: String, secret: GroupSecret) {
        val reg = Reg()
        regs[groupId] = reg // registered before the listener can fire; callbacks wait for the lock held by our caller
        reg.registration = col(groupId).addSnapshotListener(MetadataChanges.INCLUDE) { snap, err ->
            if (err != null) { onListenError(groupId, reg, err); return@addSnapshotListener }
            if (snap == null) return@addSnapshotListener

            val incoming = ArrayList<Op>()
            for (change in snap.documentChanges) {
                if (change.type == DocumentChange.Type.ADDED || change.type == DocumentChange.Type.MODIFIED) {
                    parse(secret, change.document)?.let { incoming.add(it) }
                }
            }
            if (incoming.isNotEmpty()) scope.launch { repo.receive(groupId, incoming) }

            val fromServer = !snap.metadata.isFromCache
            synchronized(lock) {
                if (regs[groupId] !== reg) return@synchronized
                serverOk[groupId] = fromServer
                if (fromServer) {
                    failures.remove(groupId)
                    lastError = null
                    if (!reg.uploadedMissing) {
                        reg.uploadedMissing = true
                        uploadMissing(groupId, snap.documents.map { it.id }.toSet())
                    }
                }
                publish()
            }
            if (fromServer) listener.onActivity()
        }
    }

    private fun onListenError(groupId: String, reg: Reg, e: Exception) {
        Log.e(TAG, "Firestore listen error for $groupId: ${e.message}", e)
        val denied = (e as? FirebaseFirestoreException)?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
        synchronized(lock) {
            if (regs[groupId] !== reg) return
            regs.remove(groupId)?.registration?.remove()
            serverOk[groupId] = false
            lastError = if (denied) DENIED_MESSAGE else "Cloud sync problem: ${e.message ?: e.javaClass.simpleName}. Retrying…"
            val n = (failures[groupId] ?: 0) + 1
            failures[groupId] = n
            publish()
            val wait = minOf(5_000L * n, 60_000L)
            scope.launch {
                delay(wait)
                refresh()
            }
        }
    }

    private fun publish() {
        val uid = AuthManager.uid
        val connected = uid != null && networkUp && (
            if (regs.isEmpty()) true else serverOk.values.any { it }
        )
        listener.onState(connected, lastError)
    }

    // ------------------------------------------------------------------ documents

    private fun parse(secret: GroupSecret, doc: DocumentSnapshot): Op? {
        val u = doc.getString("u")?.takeIf { it.isNotEmpty() } ?: return null
        val o = doc.getString("o") ?: return null
        val s = doc.getLong("s") ?: return null
        val p = doc.getString("p") ?: return null
        if (doc.id != "${o}_$s") return null
        val bytes = secret.open(p) ?: return null // not sealed with this group's key: forged or foreign data
        val op = runCatching { AppJson.decodeFromString<Op>(String(bytes, Charsets.UTF_8)) }.getOrNull() ?: return null
        if (op.o != o || op.s != s) return null
        return op.copy(u = u)
    }

    /** Uploads ops of this device that the server does not have yet. Runs after the first server answer. */
    private fun uploadMissing(groupId: String, inCloud: Set<String>) {
        val st = repo.store(groupId) ?: return
        val missing = st.index.all().filter { it.o == st.origin && it.u == AuthManager.uid && docId(it) !in inCloud }
        if (missing.isNotEmpty()) upload(groupId, missing)
    }

    private fun docId(op: Op) = "${op.o}_${op.s}"

    /** Writes ops to the cloud. Firestore keeps unsent writes on disk and retries them until they are accepted. */
    fun upload(groupId: String, ops: List<Op>) {
        if (ops.isEmpty()) return
        val st = repo.store(groupId) ?: return
        val c = col(groupId)
        for (op in ops) {
            val id = docId(op)
            if (op.u.isEmpty()) continue
            val first = synchronized(lock) { uploaded.add("$groupId/$id") }
            if (!first) continue // already sent (or being sent)
            val data = mapOf(
                "o" to op.o,
                "s" to op.s,
                "u" to op.u,
                "p" to st.secret.seal(AppJson.encodeToString(op.copy(u = "")).toByteArray(Charsets.UTF_8)),
            )
            c.document(id).set(data)
                .addOnSuccessListener { listener.onActivity() }
                .addOnFailureListener { e ->
                    Log.e(TAG, "Failed to upload op $id: ${e.message}", e)
                    synchronized(lock) {
                        uploaded.remove("$groupId/$id") // allows a retry on the next listener start
                        val denied = (e as? FirebaseFirestoreException)?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
                        lastError = if (denied) DENIED_MESSAGE else "Upload failed: ${e.message}"
                        publish()
                    }
                }
        }
    }

    companion object {
        private const val TAG = "FirebaseTransport"
        const val COLLECTION = "groups_v2"
        private const val DENIED_MESSAGE =
            "Cloud access was denied. Publish firestore.rules in the Firebase Console (Firestore Database → Rules)."
    }
}
