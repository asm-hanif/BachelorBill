package com.asmhanif.bachelorbill.core

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

/** All money is a Long in minor units (paisa). No floating point anywhere in billing. */
object Money {
    private const val MAX = 100_000_000_000L // 1 billion taka

    fun parse(text: String): Long? {
        val clean = text.trim().replace(",", "").replace("৳", "").replace(" ", "")
        if (clean.isEmpty()) return null
        val v = clean.toBigDecimalOrNull() ?: return null
        if (v.signum() < 0) return null
        val paisa = v.setScale(2, RoundingMode.HALF_UP).movePointRight(2).toBigInteger()
        if (paisa.bitLength() > 62) return null
        val l = paisa.toLong()
        return if (l > MAX) null else l
    }

    fun format(paisa: Long, symbol: String = "৳"): String {
        val neg = paisa < 0
        val abs = Math.abs(paisa)
        val whole = abs / 100
        val frac = (abs % 100).toInt()
        val w = String.format(Locale.US, "%,d", whole)
        val body = if (frac == 0) w else String.format(Locale.US, "%s.%02d", w, frac)
        return (if (neg) "-" else "") + symbol + body
    }

    /** Plain editable text for an amount, e.g. 125050 -> "1250.5" */
    fun toInput(paisa: Long): String {
        val whole = paisa / 100
        val frac = (paisa % 100).toInt()
        return when {
            frac == 0 -> whole.toString()
            frac % 10 == 0 -> "$whole.${frac / 10}"
            else -> String.format(Locale.US, "%d.%02d", whole, frac)
        }
    }

    /** Per-meal rate for display only (never used for the actual split). */
    fun rate(market: Long, meals: Long): String {
        if (meals <= 0) return format(0)
        val r = BigDecimal(market).divide(BigDecimal(meals), 4, RoundingMode.HALF_UP).movePointLeft(2)
            .setScale(2, RoundingMode.HALF_UP)
        return "৳" + r.toPlainString()
    }
}
