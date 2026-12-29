package com.khoryz666.waypoint.core

import java.time.LocalDate
import java.time.ZoneId

data class Label(val kind: Kind, val name: String, val used: Long)
/** [likely] is not kept: the phone works it out each time the app opens. */
data class ScrollApp(val id: String, val name: String, val picked: Boolean, val likely: Boolean = false)
data class Backup(val account: String? = null, val nightly: Boolean = false, val last: Long = 0, val error: String? = null)
/** One backup in Drive, named after the phone it came from. */
data class Copy(val id: String, val name: String, val made: Long) { val phone get() = name.split('_').getOrNull(1) }

/** The newest backup of every phone, the one from [phone] first. */
fun List<Copy>.newest(phone: String) = sortedByDescending { it.made }.distinctBy { it.phone }.sortedBy { it.phone != phone }

/** All that is kept on the phone. */
data class State(
    val log: Log = Log(),
    val labels: List<Label> = emptyList(),
    val apps: List<ScrollApp> = emptyList(),
    val prefs: Prefs = Prefs(),
    val said: Said = Said(),
    val backup: Backup = Backup(),
    /** When the ten minutes end, while they run. */
    val tinyEnd: Long? = null,
    /** App use is read up to here. */
    val readUntil: Long = 0,
    val welcomed: Boolean = false,
)

/** Apps most people scroll in. They start switched on. */
val USUAL = setOf(
    "com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "com.ss.android.ugc.aweme", "com.instagram.android",
    "com.instagram.barcelona", "com.google.android.youtube", "com.twitter.android", "com.facebook.katana", "com.facebook.lite",
    "com.reddit.frontpage", "com.snapchat.android", "com.xingin.xhs", "tv.danmaku.bili", "com.bstar.intl", "com.pinterest",
    "com.tumblr", "com.sina.weibo", "com.kwai.video", "com.smile.gifmaker", "video.like", "com.bd.nproject", "tv.twitch.android.app",
)

/** The apps to write down: picked ones, usual ones that were switched off, and those with time on record. Never all that is installed. */
fun State.keptApps(): List<ScrollApp> {
    val used = log.scrolls.mapTo(HashSet()) { it.app }
    return apps.filter { it.picked || it.id in USUAL || it.id in used }
}

/** What only the phone can do. */
interface Host {
    fun changed(old: State, new: State)
    fun pickTime(minute: Int, done: (Int) -> Unit)
    fun askText(title: String, done: (String) -> Unit)
    fun confirm(title: String, text: String, button: String, done: () -> Unit)
    /** Asks for notifications, then for usage access. */
    fun askAccess()
    val hasAccess: Boolean
    val version: String
    fun signIn()
    fun backUp()
    fun restore()
    fun export()
    fun deleteAll()
}

sealed interface Route {
    data object Welcome : Route
    data object Apps : Route
    data object Today : Route
    data class Past(val span: Span, val back: Int) : Route
    data class Day(val date: LocalDate) : Route
    data object Edit : Route
    data class Labels(val forEdit: Boolean) : Route
    data object Settings : Route
    data object BackupPage : Route
}

/** The stretch on the Edit sheet. [end] is null while it runs. */
data class Draft(
    val date: LocalDate,
    val kind: Kind,
    val label: String?,
    val start: Long,
    val end: Long?,
    val was: Block?,
)

class Toast(val text: String, val undo: State?, val until: Long)

/** Every action in the app. Screens call these, and so do notifications and widgets. */
class App(
    state: State,
    private val host: Host,
    val zone: () -> ZoneId,
    private val clock: () -> Long,
) {
    var state = state
        private set
    var stack: List<Route> = listOf(if (state.welcomed) Route.Today else Route.Welcome)
        private set
    var draft: Draft? = null
        private set
    var toast: Toast? = null
        private set
    var busy: String? = null
    /** The scrolling apps list shows every app, not only the picked and likely ones. */
    var allApps = false
        private set

    val now: Long get() = clock()
    val route: Route get() = stack.last()
    val hasAccess: Boolean get() = host.hasAccess
    val version: String get() = host.version
    fun days() = Days(state.log, zone(), now)

    fun set(new: State) {
        val old = state
        if (new == old) return
        state = new
        host.changed(old, new)
    }

    fun say(text: String, undo: State? = null) { toast = Toast(text, undo, now + if (undo != null) 6_000 else 3_500) }
    fun undo() {
        val before = toast?.undo ?: return
        // App use read in the meantime stays.
        set(before.copy(readUntil = state.readUntil, said = state.said, backup = state.backup))
        toast = null
    }

    // Moving around

    fun go(r: Route) { if (r is Route.Apps) allApps = false; stack = if (r is Route.Today) listOf(r) else if (r is Route.Past && route is Route.Past) stack.dropLast(1) + r else stack + r }
    fun back(): Boolean {
        if (stack.size < 2) return false
        if (route is Route.Edit) draft = null
        stack = stack.dropLast(1)
        return true
    }

    // Timing

    private fun recent(kind: Kind) = state.labels.filter { it.kind == kind }.maxByOrNull { it.used }?.name

    /** Starts [kind], or stops it when it already runs. Work picks up its last label. */
    fun tap(kind: Kind) = if (state.log.running?.kind == kind) stop() else start(kind)

    fun start(kind: Kind) {
        if (state.log.running?.kind == kind) return
        val label = if (kind == Kind.WORK) recent(kind) else null
        set(state.copy(log = state.log.switch(kind, label, now), tinyEnd = null))
    }

    fun stop() = set(state.copy(log = state.log.switch(null, null, now), tinyEnd = null))

    /** Ten minutes of work, or of rest. Longer work just gets a fresh end. */
    fun tiny(kind: Kind = Kind.WORK) {
        start(kind)
        set(state.copy(tinyEnd = now + TINY))
    }

    fun keepGoing() = set(state.copy(tinyEnd = null))

    fun label(name: String?) {
        val d = draft
        val kind = d?.kind ?: state.log.running?.kind ?: return
        val labels = if (name == null) state.labels else
            state.labels.filterNot { it.kind == kind && it.name == name } + Label(kind, name, now)
        if (d != null) {
            set(state.copy(labels = labels))
            draft = d.copy(label = name)
        } else {
            val run = state.log.running ?: return
            set(state.copy(labels = labels, log = state.log.copy(sessions = state.log.sessions - run + run.copy(label = name))))
        }
        back()
    }

    fun newLabel() = host.askText("New label") { text ->
        val name = text.trim().take(24)
        if (name.isNotEmpty()) label(name)
    }

    fun labels(kind: Kind): List<String> = state.labels.filter { it.kind == kind }.sortedByDescending { it.used }.take(6).map { it.name }

    // Fixing the past

    fun edit(date: LocalDate, b: Block) {
        draft = Draft(date, b.kind, b.label, b.start, if (b.running) null else b.end, b)
        go(Route.Edit)
    }

    /** A new stretch, ready to drag: the last hour of the day. */
    fun add(date: LocalDate) {
        val d = days()
        val end = d.end(date)
        draft = Draft(date, Kind.WORK, null, maxOf(end - HOUR, d.start(date)), end, null)
        go(Route.Edit)
    }

    /** How far the ends of the draft may move. */
    fun room(d: Draft): LongRange {
        val days = days()
        val b = d.was
        if (b == null) return days.end(d.date).let { maxOf(it - 6 * HOUR, days.start(d.date)).coerceAtMost(it - 5 * MINUTE)..it }
        val length = (d.end ?: now) - d.start
        val pad = maxOf(45 * MINUTE, length / 2)
        val sleeps = d.kind == Kind.SLEEP || b.kind == Kind.SLEEP
        val low = if (sleeps) d.start - 6 * HOUR else days.start(d.date)
        val high = if (sleeps) now else days.end(d.date)
        return maxOf(low, b.start - pad)..maxOf(minOf(high, b.end + pad, now), b.start + 5 * MINUTE)
    }

    fun draftKind(kind: Kind) {
        val d = draft ?: return
        draft = d.copy(kind = kind, label = if (kind == d.kind) d.label else if (kind == d.was?.kind) d.was.label else null)
    }

    fun draftStart(t: Long) { draft = draft?.let { it.copy(start = t.coerceIn(room(it).first, (it.end ?: now) - MINUTE)) } }
    fun draftEnd(t: Long) { draft = draft?.let { if (it.end == null) it else it.copy(end = t.coerceIn(it.start + MINUTE, maxOf(now, it.start + MINUTE))) } }

    /** Sets an end by the clock: the moment nearest to where it was. */
    fun pickEdge(start: Boolean) {
        val d = draft ?: return
        val t = (if (start) d.start else d.end) ?: return
        val z = java.time.Instant.ofEpochMilli(t).atZone(zone())
        host.pickTime(z.hour * 60 + z.minute) { m ->
            val near = (-1L..1L).map { z.toLocalDate().plusDays(it).atTime(m / 60, m % 60).atZone(zone()).toInstant().toEpochMilli() }
                .minByOrNull { kotlin.math.abs(it - t) }!!
            if (start) draft = d.copy(start = near.coerceAtMost((d.end ?: now) - MINUTE)) else draftEnd(near)
        }
    }

    /** Keeps the first half as it is and edits the second. */
    fun split() {
        val d = draft ?: return
        val b = d.was ?: return
        val middle = d.start + ((d.end ?: now) - d.start) / 2 / MINUTE * MINUTE
        draft = d.copy(start = middle, was = b.copy(start = middle))
    }

    fun saveDraft() {
        val d = draft ?: return
        val b = d.was
        if (b != null && b.kind == d.kind && b.label == d.label && b.start == d.start && (d.end == null || b.end == d.end)) {
            confirmNight(d.start)
            back()
            return
        }
        val before = state
        var log = state.log
        if (b != null) {
            if (b.kind == Kind.SCROLL) log = log.eraseScrolls(b.start, b.end)
            else if (b.timed) log = log.erase(b.start, if (b.running) Long.MAX_VALUE else b.end)
        }
        // Calling it sleep means there was no scrolling in it.
        if (d.kind == Kind.SLEEP) log = log.eraseScrolls(d.start, d.end ?: now)
        log = if (d.kind == Kind.SCROLL) log.eraseScrolls(d.start, d.end ?: now).insertScroll(d.start, d.end ?: now)
        else log.put(d.kind, d.label, d.start, d.end)
        set(state.copy(log = log, tinyEnd = if (b?.running == true) null else state.tinyEnd))
        back()
        say(if (b == null) "Added" else if (b.kind != d.kind) "Changed to ${d.kind.title}" else "Saved", before)
    }

    fun deleteDraft() {
        val b = draft?.was ?: return
        val before = state
        val log = if (b.kind == Kind.SCROLL) state.log.eraseScrolls(b.start, b.end)
        else state.log.erase(b.start, if (b.running) Long.MAX_VALUE else b.end)
        set(state.copy(log = log, tinyEnd = if (b.running) null else state.tinyEnd))
        back()
        say("Deleted", before)
    }

    private fun Log.insertScroll(from: Long, to: Long): Log {
        val id = (scrolls.maxOfOrNull { it.id } ?: 0) + 1
        return copy(scrolls = (scrolls + Scroll(id, "", from, to)).sortedBy { it.start })
    }

    // Nights

    /** A guessed night that nobody has confirmed. */
    val night: Session? get() = state.log.sessions.lastOrNull { it.kind == Kind.SLEEP && it.end != null }
        ?.takeIf { it.guess && now - it.end!! < 16 * HOUR }

    fun confirmNight(start: Long? = night?.start) {
        val s = state.log.sessions.lastOrNull { it.guess && it.start == start } ?: return
        set(state.copy(log = state.log.copy(sessions = state.log.sessions.map { if (it.id == s.id) it.copy(guess = false) else it })))
    }

    fun fixNight() {
        val s = night ?: return
        val end = s.end ?: return
        val days = days()
        edit(days.dayOf(s.start), Block(Kind.SLEEP, null, s.start, end, timed = true, running = false))
    }

    /** Takes a guess from the phone lying still, unless the person already said so. */
    fun guessNight(uses: List<LongRange>): Boolean {
        val log = state.log
        // What runs only marks its start: nobody knows yet when it ended.
        val timed = log.sessions.filter { it.kind != Kind.SLEEP && it.until > now - 24 * HOUR }.map { it.start..(it.end ?: it.start) }
        val gap = Night.find(uses, now, zone(), timed) ?: return false
        if (now - gap.last > 8 * HOUR || gap.last <= state.said.night) return false
        val known = log.sessions.lastOrNull { it.kind == Kind.SLEEP && it.until > gap.first && it.start < gap.last }
        if (known != null && known.end != null) return false
        // A tap on Sleep knows best when the night began. It only lacks an end.
        val start = if (known != null && known.start in gap.first - HOUR..gap.last - HOUR) known.start else gap.first
        if (known != null && log.running != known) return false
        val without = if (known != null) log.copy(sessions = log.sessions - known) else log
        // Something left running overnight ends where sleep began. It does not start again on waking.
        val base = if (without.running.let { it != null && it.start <= start }) without.erase(start, Long.MAX_VALUE) else without
        set(state.copy(log = base.eraseScrolls(start, gap.last).put(Kind.SLEEP, null, start, gap.last, guess = true), tinyEnd = state.tinyEnd.takeIf { base.running != null }, said = state.said.copy(night = gap.last)))
        return true
    }

    /** How far back to look at app use: a whole day until the night is known, then what was not read yet. */
    fun lookBack(): Long {
        val known = now - state.said.night < 16 * HOUR || state.log.running?.kind != Kind.SLEEP && days().let { it.nightBefore(it.today) } != null
        return if (known) (now - state.readUntil).coerceIn(6 * HOUR, 24 * HOUR) else 24 * HOUR
    }

    /** Takes in what the phone noted since last time. */
    fun read(uses: List<Use>) {
        val picked = state.apps.filter { it.picked }.map { it.id }.toSet()
        val from = maxOf(state.readUntil, days().let { it.start(it.today) }.takeIf { state.readUntil == 0L } ?: 0)
        // An app that flashes past while switching was not scrolled in.
        val new = uses.filter { it.app in picked && it.end > from && (it.open || it.end - it.start >= 5_000) }.map { Scroll(0, it.app, maxOf(it.start, from), it.end) }
        set(state.copy(log = if (new.isEmpty()) state.log else state.log.addScrolls(new), readUntil = now))
    }

    // Reminders

    /** The next thing to say, if any. It is marked as said. */
    fun notice(scrollingSince: Long?): Notice? {
        val (notice, said) = Notices(days(), state.prefs, state.said, state.tinyEnd).due(scrollingSince) ?: return null
        set(state.copy(said = said, tinyEnd = if (notice == Notice.TINY) null else state.tinyEnd))
        return notice
    }

    fun nextAlarm(): Long? = Notices(days(), state.prefs, state.said, state.tinyEnd).next()

    // Settings

    fun welcome() = set(state.copy(welcomed = true))
    fun showAllApps() { allApps = true }
    fun toggleApp(id: String) = set(state.copy(apps = state.apps.map { if (it.id == id) it.copy(picked = !it.picked) else it }))
    fun allow() { welcome(); go(Route.Today); host.askAccess() }
    fun skip() { welcome(); go(Route.Today) }
    fun access() = host.askAccess()

    private fun cycle(now: Int, vararg all: Int) = all[(all.indexOf(now) + 1) % all.size]
    fun nextNudge() = set(state.copy(prefs = state.prefs.copy(nudge = cycle(state.prefs.nudge, 5, 10, 15, 20, 0))))
    fun nextLong() = set(state.copy(prefs = state.prefs.copy(long = cycle(state.prefs.long, 60, 90, 120, 0))))
    fun pickBed() = host.pickTime(state.prefs.bed) { set(state.copy(prefs = state.prefs.copy(bed = it))) }

    fun signIn() = host.signIn()
    fun nightly() = set(state.copy(backup = state.backup.copy(nightly = !state.backup.nightly)))
    fun backUp() = host.backUp()
    fun export() = host.export()
    fun restore() {
        if (state.log == Log()) host.restore()
        else host.confirm("Restore?", "The backup replaces what is on this phone.", "Restore") { host.restore() }
    }
    fun deleteAll() = host.confirm("Delete everything?", "This phone forgets your whole history. Backups in your Drive stay.", "Delete") { host.deleteAll() }

    companion object { const val TINY = 10 * MINUTE }
}
