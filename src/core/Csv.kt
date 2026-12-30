package com.khoryz666.waypoint.core

import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** The whole history as a table any spreadsheet opens. */
object Csv {
    fun of(log: Log, apps: List<ScrollApp>, zone: ZoneId): String {
        val names = apps.associate { it.id to it.name }
        fun time(t: Long?) = t?.let { Instant.ofEpochMilli(it).atZone(zone).toOffsetDateTime().truncatedTo(ChronoUnit.SECONDS).toString() } ?: ""
        // A leading = + - @ tab or CR would run as a formula in a spreadsheet.
        fun cell(s: String) = (if (s.firstOrNull() in setOf('=', '+', '-', '@', '\t', '\r')) "'$s" else s).let { if (it.any { c -> c in ",\"\n\r" }) "\"${it.replace("\"", "\"\"")}\"" else it }
        val rows = log.sessions.map { it.start to "${it.kind.title},${cell(it.label ?: "")},${time(it.start)},${time(it.end)}" } +
            log.scrolls.map { it.start to "Scrolling,${cell(names[it.app] ?: it.app)},${time(it.start)},${time(it.end)}" }
        return "kind,label,start,end\n" + rows.sortedBy { it.first }.joinToString("") { it.second + "\n" }
    }
}
