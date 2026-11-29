package com.asmhanif.bachelorbill.sync

import android.content.Context
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Finds group devices around you and connects to them with no internet.
 * Google's Nearby Connections discovers devices over Bluetooth (BLE + classic), connects them, and only
 * upgrades to Wi-Fi when a large transfer needs it; our payloads are tiny so it normally stays on Bluetooth.
 *
 * Devices only talk to each other if they share a group: the advertised name carries the public group tags
 * and everything on the wire is encrypted with the group key anyway.
 */
class NearbyTransport(
    private val ctx: Context,
    private val deviceId: () -> String,
    private val tags: () -> List<String>,
    private val handler: TransportHandler,
) : Transport {
    override val name = "nearby"

    private val client by lazy { Nearby.getConnectionsClient(ctx) }
    private val connected = ConcurrentHashMap.newKeySet<String>()
    private val pending = ConcurrentHashMap.newKeySet<String>()
    private val known = ConcurrentHashMap<String, String>() // endpointId -> advertised name
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var maintenance: Job? = null
    @Volatile private var running = false
    @Volatile var error: String? = null
        private set

    override fun peerCount() = connected.size

    private fun myName() = "BB1|${deviceId()}|" + tags().joinToString(",")

    private fun parse(n: String): Pair<String, Set<String>>? {
        val p = n.split("|")
        return if (p.size >= 3 && p[0] == "BB1") p[1] to p[2].split(",").toSet() else null
    }

    private fun shares(n: String) = parse(n)?.second?.any { it in tags() } == true

    @Synchronized
    override fun start() {
        if (running) return
        if (tags().isEmpty()) return
        running = true
        begin()
        maintenance = scope.launch {
            while (isActive) {
                delay(5_000)
                // Re-try endpoints we saw but are not connected to (e.g. after a dropped link).
                known.forEach { (id, n) -> maybeConnect(id, n) }
            }
        }
    }

    private fun begin() {
        if (tags().isEmpty()) return
        try {
            client.startAdvertising(
                myName(), SERVICE_ID, lifecycle,
                AdvertisingOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build()
            ).addOnFailureListener { fail("advertising", it) }
            client.startDiscovery(
                SERVICE_ID, discovery,
                DiscoveryOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build()
            ).addOnFailureListener { fail("discovery", it) }
        } catch (e: Exception) {
            fail("start", e)
        }
    }

    private fun fail(what: String, e: Exception) {
        // "already advertising/discovering" is harmless; everything else is shown in the UI.
        val msg = e.message.orEmpty()
        if (msg.contains("8001") || msg.contains("8002") || msg.contains("ALREADY")) return
        error = "Nearby $what failed: ${msg.ifBlank { e.javaClass.simpleName }}"
    }

    @Synchronized
    override fun stop() {
        running = false
        maintenance?.cancel()
        runCatching { client.stopAdvertising(); client.stopDiscovery(); client.stopAllEndpoints() }
        val gone = connected.toList()
        connected.clear(); pending.clear(); known.clear()
        gone.forEach { handler.onPeerDown(this, it) }
    }

    @Synchronized
    override fun refresh() {
        if (!running) { start(); return }
        runCatching { client.stopAdvertising(); client.stopDiscovery() }
        begin()
    }

    override fun send(peerId: String, line: String) {
        if (peerId in connected) client.sendPayload(peerId, Payload.fromBytes(line.toByteArray(Charsets.UTF_8)))
    }

    override fun broadcast(line: String, exceptPeer: String?) {
        val targets = connected.filter { it != exceptPeer }
        if (targets.isNotEmpty()) client.sendPayload(targets, Payload.fromBytes(line.toByteArray(Charsets.UTF_8)))
    }

    /** Only the device with the smaller id starts a connection; the other waits. No collisions. */
    private fun maybeConnect(endpointId: String, advertised: String) {
        val (peerDevice, _) = parse(advertised) ?: return
        if (!shares(advertised)) return
        if (endpointId in connected || endpointId in pending) return
        if (deviceId() >= peerDevice) return
        pending.add(endpointId)
        client.requestConnection(myName(), endpointId, lifecycle)
            .addOnFailureListener { pending.remove(endpointId) }
    }

    private val discovery = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            known[endpointId] = info.endpointName
            maybeConnect(endpointId, info.endpointName)
        }

        override fun onEndpointLost(endpointId: String) {
            known.remove(endpointId)
        }
    }

    private val lifecycle = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            if (!shares(info.endpointName)) {
                client.rejectConnection(endpointId)
                pending.remove(endpointId)
                return
            }
            pending.add(endpointId)
            client.acceptConnection(endpointId, payloads)
        }

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            pending.remove(endpointId)
            if (result.status.isSuccess) {
                error = null
                connected.add(endpointId)
                handler.onPeerUp(this@NearbyTransport, endpointId)
            }
        }

        override fun onDisconnected(endpointId: String) {
            pending.remove(endpointId)
            if (connected.remove(endpointId)) handler.onPeerDown(this@NearbyTransport, endpointId)
        }
    }

    private val payloads = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            val bytes = payload.asBytes() ?: return
            handler.onLine(this@NearbyTransport, endpointId, String(bytes, Charsets.UTF_8))
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {}
    }

    companion object {
        const val SERVICE_ID = "com.asmhanif.bachelorbill.sync"
    }
}
