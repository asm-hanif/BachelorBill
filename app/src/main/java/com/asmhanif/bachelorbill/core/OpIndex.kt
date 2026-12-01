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

/** All ops of one group, indexed per origin. Adding the same (origin, seq) twice is a no-op. */
class OpIndex {
    private val byOrigin = HashMap<String, TreeMap<Long, Op>>()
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
        return true
    }

    @Synchronized
    fun nextSeq(origin: String): Long = (byOrigin[origin]?.lastKey() ?: 0L) + 1

    @Synchronized
    fun all(): List<Op> = byOrigin.values.flatMap { it.values }
}
