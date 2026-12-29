package com.khoryz666.waypoint.core

import java.time.Instant
import java.time.ZoneId

/** Guesses last night from when the phone lay still. */
object Night {
    /**
     * [uses] are stretches with an app open. A look at the clock does not end a night.
     * [timed] is what the person timed, in order. The night fits around it, because buttons outside the app open nothing.
     */
    fun find(uses: List<LongRange>, now: Long, zone: ZoneId, timed: List<LongRange> = emptyList()): LongRange? {
        val real = ArrayList<LongRange>()
        for (u in uses.filter { it.last > now - 24 * HOUR }.sortedBy { it.first }) {
            val last = real.lastOrNull()
            if (last != null && u.first - last.last < MINUTE) {
                real[real.size - 1] = last.first..maxOf(last.last, u.last)
            } else {
                real += u
            }
        }
        val used = real.filter { it.last - it.first >= 2 * MINUTE }
        val gap = used.zipWithNext { a, b -> a.last..b.first }.flatMap { g ->
            val inside = timed.filter { it.last > g.first && it.first < g.last }
            (listOf(g.first) + inside.map { it.last }).zip(inside.map { it.first } + g.last) { a, b -> a..b }
        }.maxByOrNull { it.last - it.first } ?: return null
        val length = gap.last - gap.first
        if (length < NIGHT || length > 16 * HOUR) return null
        // A phone left at home all afternoon is not sleep.
        val middle = Instant.ofEpochMilli(gap.first + length / 2).atZone(zone).hour
        return gap.takeIf { middle < 11 || middle >= 23 }
    }
}
