package com.asmhanif.bachelorbill.sync

import com.asmhanif.bachelorbill.core.GroupSecret
import com.asmhanif.bachelorbill.core.Op
import com.asmhanif.bachelorbill.data.AppJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

/**
 * One sync message.
 *  t="hello": "here is what I have" (v = my vector). The receiver answers with every op I am missing
 *             and, unless re=true, with its own hello so that I send back what it is missing.
 *  t="ops"  : a batch of ops (a reply, or a live push of a fresh change).
 * f = sender device, to = intended receiver device (null = anyone; used on the shared internet relay).
 */
@Serializable
data class Msg(
    val t: String,
    val f: String,
    val to: String? = null,
    val v: Map<String, Long>? = null,
    val ops: List<Op>? = null,
    val re: Boolean = false,
)

object Wire {
    /** Sealed line: "<group tag>.<AES-GCM(msg)>". The tag is public (used to find the group), the rest is secret. */
    fun encode(secret: GroupSecret, msg: Msg): String =
        secret.tag + "." + secret.seal(AppJson.encodeToString(msg).toByteArray(Charsets.UTF_8))

    fun tagOf(line: String): String? = line.indexOf('.').takeIf { it > 0 }?.let { line.substring(0, it) }

    fun decode(secret: GroupSecret, line: String): Msg? {
        val i = line.indexOf('.')
        if (i <= 0) return null
        val bytes = secret.open(line.substring(i + 1)) ?: return null
        return runCatching { AppJson.decodeFromString<Msg>(String(bytes, Charsets.UTF_8)) }.getOrNull()
    }

    /** Splits ops into batches that stay far below Bluetooth's 32 KB payload limit. */
    fun chunk(ops: List<Op>, maxBytes: Int = 12_000): List<List<Op>> {
        val out = ArrayList<List<Op>>()
        var cur = ArrayList<Op>()
        var size = 0
        for (op in ops) {
            val n = AppJson.encodeToString(op).toByteArray(Charsets.UTF_8).size + 2
            if (cur.isNotEmpty() && size + n > maxBytes) { out.add(cur); cur = ArrayList(); size = 0 }
            cur.add(op); size += n
        }
        if (cur.isNotEmpty()) out.add(cur)
        return out
    }
}

interface TransportHandler {
    fun onPeerUp(t: Transport, peerId: String)
    fun onPeerDown(t: Transport, peerId: String)
    fun onLine(t: Transport, peerId: String, line: String)
}

interface Transport {
    val name: String
    fun start()
    fun stop()
    /** Restart discovery/room membership after the set of groups changed. */
    fun refresh()
    fun send(peerId: String, line: String)
    fun broadcast(line: String, exceptPeer: String? = null)
    fun peerCount(): Int
}
