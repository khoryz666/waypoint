package com.khoryz666.waypoint.core

/** One thing the phone noted: an app came to the front, went away, or the screen went dark. */
data class Seen(val at: Long, val type: Type, val app: String = "") {
    enum class Type {
        OPEN, CLOSE, DARK;

        companion object {
            /**
             * From Android's own number for the event. ACTIVITY_STOPPED (23) stays out: it comes after the pause, and
             * when an app opens a second page of its own, also after that page has opened.
             */
            fun of(event: Int): Type? = when (event) {
                1 -> OPEN // ACTIVITY_RESUMED
                2 -> CLOSE // ACTIVITY_PAUSED
                16, 26 -> DARK // SCREEN_NON_INTERACTIVE, DEVICE_SHUTDOWN
                else -> null
            }
        }
    }
}

/** An app was on screen. [open] means it still is. */
data class Use(val app: String, val start: Long, val end: Long, val open: Boolean = false)

object Uses {
    fun of(events: List<Seen>, now: Long): List<Use> {
        val out = ArrayList<Use>()
        var app: String? = null
        var since = 0L
        fun close(at: Long) {
            app?.let { if (at > since) out += Use(it, since, at) }
            app = null
        }
        for (e in events) when (e.type) {
            Seen.Type.OPEN -> if (app != e.app) { close(e.at); app = e.app; since = e.at }
            Seen.Type.CLOSE -> if (app == e.app) close(e.at)
            Seen.Type.DARK -> close(e.at)
        }
        app?.let { if (now > since) out += Use(it, since, now, open = true) }
        return out
    }

    /** When the current scrolling began. Two minutes away do not break it. */
    fun scrollingSince(uses: List<Use>, picked: Set<String>): Long? {
        if (uses.lastOrNull()?.let { it.open && it.app in picked } != true) return null
        var since = Long.MAX_VALUE
        for (u in uses.asReversed()) {
            if (u.app !in picked) continue
            if (since != Long.MAX_VALUE && since - u.end > 2 * MINUTE) break
            since = u.start
        }
        return since
    }
}
