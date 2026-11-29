package com.asmhanif.bachelorbill.core

import java.util.TreeMap

/** Hybrid logical clock: wall time that never goes backwards and always moves past anything we have seen. */
class Hlc(private val now: () -> Long = { System.currentTimeMillis() }) {
    private var ts = 0L
    private var cnt = 0

    @Synchronized
    fun next(): Pair<Long, Int> {
        val wall = now()
        if (wall > ts) { ts = wall; cnt = 0 } else cnt++
        return ts to cnt
    }

    @Synchronized
    fun observe(t: Long, c: Int) {
        if (t > ts) { ts = t; cnt = c } else if (t == ts && c > cnt) cnt = c
    }
}

/**
 * All ops of one group, indexed per origin device. The "vector" (origin -> highest contiguous seq)
 * is all a peer needs to tell us which ops we are missing.
 */
class OpIndex {
    private val byOrigin = HashMap<String, TreeMap<Long, Op>>()
    private val contig = HashMap<String, Long>()
    var size = 0
        private set

    /** @return true if the op was new. */
    @Synchronized
    fun add(op: Op): Boolean {
        if (op.s <= 0) return false
        val m = byOrigin.getOrPut(op.o) { TreeMap() }
        if (m.containsKey(op.s)) return false
        m[op.s] = op
        size++
        var c = contig[op.o] ?: 0L
        while (m.containsKey(c + 1)) c++
        contig[op.o] = c
        return true
    }

    @Synchronized
    fun vector(): Map<String, Long> = HashMap(contig)

    /** Everything the holder of [peer] does not have yet. */
    @Synchronized
    fun missingFor(peer: Map<String, Long>): List<Op> {
        val out = ArrayList<Op>()
        for ((origin, m) in byOrigin) {
            val have = peer[origin] ?: 0L
            out.addAll(m.tailMap(have, false).values)
        }
        return out
    }

    @Synchronized
    fun nextSeq(origin: String): Long = (byOrigin[origin]?.lastKey() ?: 0L) + 1

    @Synchronized
    fun all(): List<Op> = byOrigin.values.flatMap { it.values }

    /** True if some origin has ops beyond a gap, i.e. we are missing ops in the middle. */
    @Synchronized
    fun hasGaps(): Boolean = byOrigin.any { (o, m) -> (m.lastKey() ?: 0L) > (contig[o] ?: 0L) }
}
