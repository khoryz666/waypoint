package com.khoryz666.waypoint.core

enum class Kind(val title: String) { WORK("Work"), SELF("Self"), SLEEP("Sleep"), SCROLL("Scrolling") }

const val MINUTE = 60_000L
const val HOUR = 60 * MINUTE

/** A stretch of time the person chose. No [end] means it is running. A [guess] waits for a yes. */
data class Session(
    val id: Long,
    val kind: Kind,
    val label: String?,
    val start: Long,
    val end: Long?,
    val guess: Boolean = false,
) {
    val until: Long get() = end ?: Long.MAX_VALUE
}

/** Time spent in a scrolling app. It lies on top of sessions. */
data class Scroll(val id: Long, val app: String, val start: Long, val end: Long)

/** Everything that was recorded. Sessions are sorted and never overlap. */
data class Log(val sessions: List<Session> = emptyList(), val scrolls: List<Scroll> = emptyList()) {
    val running: Session? get() = sessions.lastOrNull()?.takeIf { it.end == null }

    private fun nextId() = (sessions.maxOfOrNull { it.id } ?: 0) + 1

    /** Clears [from, to). A session across the gap keeps both of its sides. */
    fun erase(from: Long, to: Long): Log {
        var id = nextId()
        val kept = sessions.flatMap { s ->
            if (s.until <= from || s.start >= to) return@flatMap listOf(s)
            listOfNotNull(
                s.copy(end = from).takeIf { s.start < from },
                s.copy(id = if (s.start < from) id++ else s.id, start = to).takeIf { s.until > to },
            )
        }
        return copy(sessions = kept)
    }

    /** Records a stretch over whatever was there. Equal neighbours become one. */
    fun put(kind: Kind, label: String?, start: Long, end: Long?, guess: Boolean = false): Log {
        val cleared = erase(start, end ?: Long.MAX_VALUE)
        val all = (cleared.sessions + Session(cleared.nextId(), kind, label, start, end, guess)).sortedBy { it.start }
        val merged = ArrayList<Session>()
        for (s in all) {
            val last = merged.lastOrNull()
            if (last != null && last.end == s.start && last.kind == s.kind && last.label == s.label && last.guess == s.guess) {
                merged[merged.size - 1] = last.copy(end = s.end)
            } else {
                merged += s
            }
        }
        return cleared.copy(sessions = merged)
    }

    /** Ends what runs and starts [kind]. Null only stops. Under a minute counts as a slip. */
    fun switch(kind: Kind?, label: String?, now: Long): Log {
        val run = running
        val stopped = when {
            run == null -> this
            now - run.start < MINUTE -> copy(sessions = sessions - run)
            else -> copy(sessions = sessions - run + run.copy(end = now))
        }
        return if (kind == null) stopped else stopped.put(kind, label, now, null)
    }

    /** Adds app use, oldest first. Gaps of two minutes or less close up. */
    fun addScrolls(new: List<Scroll>): Log {
        val all = scrolls.toMutableList()
        // Not the last one's id: an edited stretch in the middle may have a higher one.
        var id = scrolls.maxOfOrNull { it.id } ?: 0
        for (s in new.sortedBy { it.start }) {
            val last = all.lastOrNull()
            if (last != null && s.start - last.end <= 2 * MINUTE) {
                if (s.end > last.end) all[all.size - 1] = last.copy(end = s.end)
            } else {
                all += s.copy(id = ++id)
            }
        }
        return copy(scrolls = all)
    }

    fun eraseScrolls(from: Long, to: Long): Log {
        var id = (scrolls.maxOfOrNull { it.id } ?: 0) + 1
        return copy(scrolls = scrolls.flatMap { s ->
            if (s.end <= from || s.start >= to) return@flatMap listOf(s)
            listOfNotNull(
                s.copy(end = from).takeIf { s.start < from },
                s.copy(id = if (s.start < from) id++ else s.id, start = to).takeIf { s.end > to },
            )
        })
    }
}
