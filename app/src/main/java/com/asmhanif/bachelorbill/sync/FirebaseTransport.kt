package com.asmhanif.bachelorbill.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.asmhanif.bachelorbill.core.Op
import com.asmhanif.bachelorbill.data.Repository
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Native Firebase Firestore Transport with continuous auto-reconnection.
 * Automatically stays connected to Google Firebase Cloud Firestore (Project: bachelorbill-18257)
 * whenever the device has network connectivity.
 */
class FirebaseTransport(
    private val ctx: Context,
    private val repo: Repository,
    private val handler: TransportHandler,
) : Transport {
    override val name = "firebase"

    private val db by lazy { FirebaseFirestore.getInstance() }
    private val listeners = HashMap<String, ListenerRegistration>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val cm get() = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    @Volatile private var running = false
    @Volatile private var online = false

    private val netCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            online = true
            db.enableNetwork()
            handler.onPeerUp(this@FirebaseTransport, "firebase")
            scope.launch { listenAll() }
        }

        override fun onLost(network: Network) {
            online = false
            handler.onPeerDown(this@FirebaseTransport, "firebase")
        }
    }

    private fun isNetworkOnline(): Boolean {
        return try {
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            true
        }
    }

    override fun peerCount() = if (running && online) 1 else 0

    @Synchronized
    override fun start() {
        if (running) return
        running = true
        online = isNetworkOnline()
        runCatching { cm.registerDefaultNetworkCallback(netCallback) }
        db.enableNetwork()
        listenAll()
        handler.onPeerUp(this, "firebase")
    }

    @Synchronized
    override fun stop() {
        running = false
        runCatching { cm.unregisterNetworkCallback(netCallback) }
        listeners.values.forEach { it.remove() }
        listeners.clear()
        handler.onPeerDown(this, "firebase")
    }

    @Synchronized
    override fun refresh() {
        if (!running) return
        listeners.values.forEach { it.remove() }
        listeners.clear()
        listenAll()
    }

    private fun listenAll() {
        for (secret in repo.secrets()) {
            val groupId = secret.groupId
            if (listeners.containsKey(groupId)) continue
            val reg = db.collection("groups").document(groupId).collection("ops")
                .addSnapshotListener { snapshot, error ->
                    if (error != null || snapshot == null) return@addSnapshotListener
                    val incoming = ArrayList<Op>()
                    for (doc in snapshot.documentChanges) {
                        if (doc.type == DocumentChange.Type.ADDED) {
                            val data = doc.document.data
                            val o = data["o"] as? String ?: continue
                            val s = (data["s"] as? Number)?.toLong() ?: continue
                            val t = (data["t"] as? Number)?.toLong() ?: continue
                            val c = (data["c"] as? Number)?.toInt() ?: 0
                            val a = data["a"] as? String ?: continue
                            val k = data["k"] as? String ?: continue
                            val d = data["d"] as? String
                            incoming.add(Op(o, s, t, c, a, k, d))
                        }
                    }
                    if (incoming.isNotEmpty()) {
                        scope.launch { repo.receive(groupId, incoming) }
                    }
                }
            listeners[groupId] = reg
        }
    }

    override fun send(peerId: String, line: String) {}

    override fun broadcast(line: String, exceptPeer: String?) {}

    fun uploadOps(groupId: String, ops: List<Op>) {
        if (ops.isEmpty()) return
        val col = db.collection("groups").document(groupId).collection("ops")
        for (op in ops) {
            val docId = "${op.o}_${op.s}"
            val map = mapOf(
                "o" to op.o,
                "s" to op.s,
                "t" to op.t,
                "c" to op.c,
                "a" to op.a,
                "k" to op.k,
                "d" to op.d,
            )
            col.document(docId).set(map)
        }
    }
}
