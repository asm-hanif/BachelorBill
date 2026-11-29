package com.asmhanif.bachelorbill.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/**
 * Optional internet sync. A relay (relay/server.js in this project) only forwards the already-encrypted
 * messages between devices that joined the same group tag. It stores nothing, so every phone still keeps
 * its own copy of the data and the app keeps working when the relay or the internet is gone.
 */
class RelayTransport(
    private val ctx: Context,
    private val url: () -> String,
    private val tags: () -> List<String>,
    private val handler: TransportHandler,
) : Transport {
    override val name = "internet"

    private val http = OkHttpClient.Builder().pingInterval(25, TimeUnit.SECONDS).build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loop: Job? = null
    @Volatile private var socket: WebSocket? = null
    @Volatile private var open = false
    @Volatile private var online = false
    @Volatile private var running = false

    private val cm get() = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val netCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { online = true; connect() }
        override fun onLost(network: Network) { online = false; close() }
    }

    override fun peerCount() = if (open) 1 else 0

    @Synchronized
    override fun start() {
        if (running) return
        running = true
        runCatching { cm.registerDefaultNetworkCallback(netCallback) }
        loop = scope.launch {
            while (isActive) {
                if (online && socket == null) connect()
                delay(10_000)
            }
        }
    }

    @Synchronized
    override fun stop() {
        running = false
        loop?.cancel()
        runCatching { cm.unregisterNetworkCallback(netCallback) }
        close()
    }

    override fun refresh() { close() } // the loop reconnects with the new url / tags

    @Synchronized
    private fun connect() {
        val u = url().trim().ifEmpty { com.asmhanif.bachelorbill.data.DEFAULT_RELAY_URL }
        if (!running || u.isEmpty() || socket != null || tags().isEmpty()) return
        val request = runCatching { Request.Builder().url(u).build() }.getOrNull() ?: return
        socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                open = true
                webSocket.send("join:" + tags().joinToString(","))
                handler.onPeerUp(this@RelayTransport, PEER)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handler.onLine(this@RelayTransport, PEER, text)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = dropped(webSocket)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = dropped(webSocket)
        })
    }

    @Synchronized
    private fun dropped(ws: WebSocket) {
        if (socket === ws) {
            socket = null
            if (open) { open = false; handler.onPeerDown(this, PEER) }
        }
    }

    private fun close() {
        val s = socket
        socket = null
        if (s != null) {
            runCatching { s.close(1000, "bye") }
            if (open) { open = false; handler.onPeerDown(this, PEER) }
        }
    }

    // On a shared room, "send to one peer" and "broadcast" are the same thing; the message's `to` field filters.
    override fun send(peerId: String, line: String) { if (open) socket?.send(line) }
    override fun broadcast(line: String, exceptPeer: String?) { if (open) socket?.send(line) }

    companion object { private const val PEER = "relay" }
}
