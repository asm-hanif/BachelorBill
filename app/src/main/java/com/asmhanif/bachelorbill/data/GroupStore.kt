package com.asmhanif.bachelorbill.data

import com.asmhanif.bachelorbill.core.GroupSecret
import com.asmhanif.bachelorbill.core.Hlc
import com.asmhanif.bachelorbill.core.Op
import com.asmhanif.bachelorbill.core.OpIndex
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.io.File

/** One group's append-only op log on local storage (one JSON op per line) plus its in-memory index. */
class GroupStore(val secret: GroupSecret, dir: File, val origin: String) {
    val index = OpIndex()
    val hlc = Hlc()
    private val file = File(dir, "ops.jsonl").also { dir.mkdirs() }

    fun load(currentUid: String? = null) {
        if (!file.exists()) return
        val lines = file.readLines()
        var modified = false
        val reWrittenOps = ArrayList<Op>()
        for (line in lines) {
            if (line.isNotBlank()) {
                val op = runCatching { AppJson.decodeFromString<Op>(line) }.getOrNull()
                if (op != null) {
                    var fixedOp = op
                    if (op.o == origin && op.u.isEmpty() && !currentUid.isNullOrEmpty()) {
                        fixedOp = op.copy(u = currentUid)
                        modified = true
                    }
                    index.add(fixedOp)
                    hlc.observe(fixedOp.t, fixedOp.c)
                    reWrittenOps.add(fixedOp)
                }
            }
        }
        if (modified) {
            file.writeText(reWrittenOps.joinToString("") { AppJson.encodeToString(it) + "\n" })
        }
    }

    private fun persist(ops: List<Op>) {
        if (ops.isEmpty()) return
        val sb = StringBuilder()
        for (op in ops) sb.append(AppJson.encodeToString(op)).append('\n')
        file.appendText(sb.toString())
    }

    /** Creates, indexes and stores new local ops (entries are key to entity-json, null json = delete). */
    fun createOps(actor: String, uid: String, entries: List<Pair<String, String?>>): List<Op> {
        val out = ArrayList<Op>(entries.size)
        for ((key, data) in entries) {
            val (t, c) = hlc.next()
            val op = Op(origin, index.nextSeq(origin), t, c, actor, key, data, uid)
            index.add(op)
            out.add(op)
        }
        persist(out)
        return out
    }

    /** Stores ops received from the cloud; returns only the ones that were new. */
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
