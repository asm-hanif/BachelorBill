package com.asmhanif.bachelorbill.data

import com.asmhanif.bachelorbill.core.GroupSecret
import com.asmhanif.bachelorbill.core.Hlc
import com.asmhanif.bachelorbill.core.Op
import com.asmhanif.bachelorbill.core.OpIndex
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.io.File

/** One group's append-only op log on local storage (one JSON op per line) plus its in-memory index. */
class GroupStore(val secret: GroupSecret, dir: File, private val deviceId: String) {
    val index = OpIndex()
    val hlc = Hlc()
    private val file = File(dir, "ops.jsonl").also { dir.mkdirs() }

    fun load() {
        if (!file.exists()) return
        file.forEachLine { line ->
            if (line.isNotBlank()) {
                runCatching { AppJson.decodeFromString<Op>(line) }.getOrNull()?.let {
                    index.add(it)
                    hlc.observe(it.t, it.c)
                }
            }
        }
    }

    private fun persist(ops: List<Op>) {
        if (ops.isEmpty()) return
        val sb = StringBuilder()
        for (op in ops) sb.append(AppJson.encodeToString(op)).append('\n')
        file.appendText(sb.toString())
    }

    /** Creates, indexes and stores new local ops (entries are key to entity-json, null json = delete). */
    fun createOps(actor: String, entries: List<Pair<String, String?>>): List<Op> {
        val out = ArrayList<Op>(entries.size)
        for ((key, data) in entries) {
            val (t, c) = hlc.next()
            val op = Op(deviceId, index.nextSeq(deviceId), t, c, actor, key, data)
            index.add(op)
            out.add(op)
        }
        persist(out)
        return out
    }

    /** Stores ops received from a peer; returns only the ones that were new. */
    fun addRemote(ops: List<Op>): List<Op> {
        val fresh = ArrayList<Op>()
        for (op in ops) {
            if (index.add(op)) {
                fresh.add(op)
                hlc.observe(op.t, op.c)
            }
        }
        persist(fresh)
        return fresh
    }

    fun delete() {
        file.delete()
        file.parentFile?.delete()
    }
}
