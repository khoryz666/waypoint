import Check.same
import Check.test
import com.khoryz666.waypoint.core.*
import com.khoryz666.waypoint.core.ui.*

fun appTests() {
    fun desk() = Desk(t(17, 1905), example())
    val today = { d: Desk -> d.app.days().blocks(THU) }

    test("one tap switches, one tap stops") {
        val d = desk()
        d.tap("Start Self")
        same(Kind.SELF, d.app.state.log.running!!.kind)
        d.now += 5 * MINUTE
        d.tap("Stop Self")
        same(null, d.app.state.log.running)
    }
    test("work picks up its last label") {
        val d = desk()
        d.tap("Stop Work"); d.now += HOUR; d.tap("Start Work")
        same("Maths", d.app.state.log.running!!.label)
    }
    test("a new label lands on the running block") {
        val d = desk()
        d.tap("Label: Maths"); d.answer = "  Physics "; d.tap("New label")
        same("Physics", d.app.state.log.running!!.label)
        same("Physics", d.app.labels(Kind.WORK).first())
        same(Route.Today, d.app.route)
    }
    test("ten minutes run out and can be kept") {
        val d = desk()
        d.tap("Stop Work"); d.now += HOUR
        d.app.tiny()
        same(null, d.app.notice(null))
        d.now += 10 * MINUTE
        same(Notice.TINY, d.app.notice(null))
        same(null, d.app.state.tinyEnd)
        same(Kind.WORK, d.app.state.log.running!!.kind, "still working")
    }
    test("changing a block changes only that block, and undo brings it back") {
        val d = desk()
        val before = today(d)
        d.tap("Open today in detail"); d.tap("Chemistry"); d.tap("Self"); d.tap("Done")
        val changed = today(d)
        same(before.size, changed.size)
        same(1, before.zip(changed).count { (a, b) -> a != b })
        d.tap("Undo")
        same(before, today(d))
    }
    test("scrolling can be called work") {
        val d = desk()
        d.tap("Open today in detail"); d.tap("Scrolling"); d.tap("Work"); d.tap("Done")
        same(1L * 60 + 55, m(d.app.days().totals(THU).of(Kind.SCROLL)))
        same(3L * 60 + 35, m(d.app.days().totals(THU).of(Kind.WORK)))
    }
    test("the first run goes on when access is still there from before") {
        val d = Desk(t(17, 1905), hasAccess = true)
        d.tap("Start"); d.tap("Allow")
        same(true, d.app.state.welcomed)
    }
    test("unlikely apps wait behind All apps") {
        val d = desk(); d.tap("Settings"); d.tap("Scrolling apps")
        val names = { d.scene().layers.flatMap { it.taps }.map { it.label } }
        same(false, names().any { it.startsWith("Notes") })
        d.tap("All apps"); d.tap("Notes")
        same(true, d.app.state.apps.first { it.id == "Notes" }.picked)
    }
    test("a forgotten hour can be added") {
        val d = desk()
        d.tap("Stop Work"); d.tap("Open today in detail"); d.tap("Add")
        val grip = d.scene().layers.flatMap { it.drags }.first { it.label == "Start" }
        grip.move(20f)
        grip.move(20f)
        same(t(17, 1305), d.app.draft!!.start, "the window stays put while dragging")
        d.tap("Done")
        same(Kind.WORK, today(d).last().kind)
    }
    test("split edits the second half only") {
        val d = desk()
        d.tap("Open today in detail"); d.tap("Chemistry"); d.tap("Split"); d.tap("Self"); d.tap("Done")
        val b = today(d)
        same(t(17, 1535), b.first { it.label == "Chemistry" }.end)
        same(Kind.SELF, b.first { it.start == t(17, 1535) }.kind)
    }
    test("delete leaves untimed Self") {
        val d = desk()
        d.tap("Open today in detail"); d.tap("Chemistry"); d.tap("Delete")
        same(false, today(d).first { it.start <= t(17, 1510) && it.end > t(17, 1510) }.timed)
    }
    test("dragging an end snaps to five minutes") {
        val d = desk()
        d.tap("Open today in detail"); d.tap("Chemistry")
        val grip = d.scene().layers.flatMap { it.drags }.first { it.label == "End" }
        grip.move(grip.x + 28 - 31f)
        d.tap("Done")
        val b = today(d).first { it.label == "Chemistry" }
        check(b.end < t(17, 1600) && b.end % (5 * MINUTE) == 0L) { "${b.end}" }
    }
    test("a time can be typed across midnight") {
        val d = Desk(t(18, 900), State(welcomed = true, log = Log().put(Kind.SLEEP, null, t(17, 2330), t(18, 700))))
        d.app.edit(THU, Block(Kind.SLEEP, null, t(17, 2330), t(18, 700), true, false))
        d.minute = 30
        d.app.pickEdge(true)
        same(t(18, 30), d.app.draft!!.start)
        d.app.saveDraft()
        same(6L * 60 + 30, m(d.app.days().totals(THU).of(Kind.SLEEP)))
    }
    test("a guessed night closes yesterday and waits for a yes") {
        val d = Desk(t(17, 730), State(welcomed = true, log = Log().put(Kind.WORK, null, t(16, 2000), t(16, 2100))))
        same(true, d.app.guessNight(listOf(t(16, 2200)..t(16, 2340), t(17, 710)..t(17, 730))))
        same(7L * 60 + 30, m(d.app.days().totals(THU.minusDays(1)).of(Kind.SLEEP)))
        d.tap("Yes")
        same(null, d.app.night)
        same(false, d.app.guessNight(listOf(t(16, 2200)..t(16, 2340), t(17, 710)..t(17, 740))), "asks once")
    }
    test("a deleted guess does not come back as a question") {
        val d = Desk(t(17, 730), State(welcomed = true))
        d.app.guessNight(listOf(t(16, 2200)..t(16, 2340), t(17, 710)..t(17, 730)))
        d.tap("Fix"); d.tap("Delete")
        same(false, d.app.guessNight(listOf(t(16, 2200)..t(16, 2340), t(17, 710)..t(17, 740))))
    }
    test("a forgotten sleep timer ends when the phone is used again") {
        val d = Desk(t(17, 730), State(welcomed = true, log = Log().switch(Kind.SLEEP, null, t(16, 2330))))
        same(true, d.app.guessNight(listOf(t(16, 2200)..t(16, 2340), t(17, 710)..t(17, 730))))
        same(t(16, 2330) to t(17, 710), d.app.night!!.let { it.start to it.end })
    }
    test("work left on overnight is cut where sleep began") {
        val d = Desk(t(17, 730), State(welcomed = true, log = Log().switch(Kind.WORK, null, t(16, 2200))))
        d.app.guessNight(listOf(t(16, 2200)..t(16, 2340), t(17, 710)..t(17, 730)))
        same(1L * 60 + 40, m(d.app.days().totals(THU.minusDays(1)).of(Kind.WORK)))
        same(null, d.app.state.log.running, "it does not start again after the night")
        same(true, d.app.night != null, "so Today can ask about the night")
    }
    test("work timed while the phone lay still is kept, and the night begins after it") {
        val uses = listOf(t(16, 2200)..t(16, 2252), t(17, 800)..t(17, 830))
        val d = Desk(t(17, 830), State(welcomed = true, log = Log().put(Kind.WORK, null, t(16, 2250), t(17, 130))))
        same(true, d.app.guessNight(uses))
        same(listOf(t(16, 2250) to t(17, 130), t(17, 130) to t(17, 800)), d.app.state.log.sessions.map { it.start to it.end })
        // Awake all night, with less than a night left over.
        val up = Desk(t(17, 830), State(welcomed = true, log = Log().put(Kind.WORK, null, t(16, 2250), t(17, 600))))
        same(false, up.app.guessNight(uses))
    }
    test("work started outside the app and left on overnight does not start again") {
        val d = Desk(t(17, 830), State(welcomed = true, log = Log().switch(Kind.WORK, null, t(16, 2255))))
        same(true, d.app.guessNight(listOf(t(16, 2200)..t(16, 2252), t(17, 800)..t(17, 830))))
        same(null, d.app.state.log.running)
        same(t(16, 2255) to t(17, 800), d.app.night!!.let { it.start to it.end })
    }
    test("work started in the morning before any app was open keeps running") {
        val d = Desk(t(17, 802), State(welcomed = true, log = Log().switch(Kind.WORK, null, t(17, 745))))
        d.app.tiny()
        same(true, d.app.guessNight(listOf(t(16, 2200)..t(16, 2252), t(17, 800)..t(17, 802))))
        same(t(17, 745), d.app.state.log.running!!.start)
        same(t(17, 745), d.app.night!!.end)
        same(t(17, 812), d.app.state.tinyEnd)
    }
    test("the newest backup of every phone can be restored") {
        val all = listOf("old" to 5L, "new" to 9L, "new" to 8L, "old" to 4L, "third" to 6L).map { (phone, made) -> Copy("$phone$made", "waypoint_${phone}_2026-12-17T02:00:00Z.db.gz", made) }
        same(listOf("new9", "third6", "old5"), all.newest("new").map { it.id })
    }
    test("of the installed apps only choices and those with time are written down") {
        val apps = listOf(ScrollApp("bank", "Bank", false), ScrollApp("chess", "Chess", true), ScrollApp("com.reddit.frontpage", "Reddit", false), ScrollApp("reader", "Reader", false))
        val log = Log().addScrolls(listOf(Scroll(0, "reader", t(17, 900), t(17, 910))))
        same(listOf("Chess", "Reddit", "Reader"), State(log = log, apps = apps).keptApps().map { it.name })
    }
    test("app use is read back a whole day only while the night is open") {
        fun back(log: Log, read: Long) = Desk(t(17, 1200), State(welcomed = true, log = log, readUntil = read)).app.lookBack() / HOUR
        val slept = Log().put(Kind.SLEEP, null, t(16, 2330), t(17, 700))
        same(6, back(slept, t(17, 1159)), "a night timed by hand is known")
        same(10, back(slept, t(17, 200)), "nothing is skipped after a long stop")
        same(24, back(Log(), t(17, 1159)))
        same(24, back(Log().put(Kind.SLEEP, null, t(15, 2330), t(16, 700)).switch(Kind.SLEEP, null, t(16, 2330)), t(17, 1159)), "a sleep timer still runs")
    }
    test("words on one line never run into each other, also on a narrow phone with large text") {
        val paths = listOf(listOf(), listOf("Open today in detail"), listOf("Past"), listOf("Past", "Month"), listOf("Past", "Year"), listOf("Settings"))
        // 246 is a 320 dp phone with text at 130 %, the most SceneView allows.
        for (w in listOf(246f, 320f, 390f)) for (p in paths) {
            // Also no label and a long total: "Add label" next to "17h 30m today".
            for (d in listOf(desk(), Desk(t(17, 2130), State(welcomed = true, log = Log().switch(Kind.SELF, null, t(17, 400)))))) {
            p.forEach { d.tap(it) }
            for (l in d.scene(w = w, h = 568f).layers) {
                val spans = l.nodes.filterIsInstance<Words>().map { n ->
                    val wide = Widths.width(n.text, n.size, n.bold)
                    val x = when (n.align) { Align.LEFT -> n.x; Align.CENTER -> n.x - wide / 2; Align.RIGHT -> n.x - wide }
                    Triple(n, x, x + wide)
                }
                for (a in spans) for (b in spans) if (a !== b && kotlin.math.abs(a.first.y - b.first.y) < minOf(a.first.size, b.first.size) / 2)
                    check(a.third <= b.second || b.third <= a.second) { "\"${a.first.text}\" runs into \"${b.first.text}\" at $w in $p" }
            }
            }
        }
    }
    test("nothing on any screen leaves the window, whatever its size") {
        val paths = listOf(listOf(), listOf("Label: Maths"), listOf("Open today in detail"), listOf("Open today in detail", "Chemistry"), listOf("Past"), listOf("Past", "Month"), listOf("Past", "Year"), listOf("Settings"), listOf("Settings", "Backup"), listOf("Settings", "Scrolling apps"))
        for ((w, h) in listOf(320f to 568f, 360f to 640f, 390f to 844f, 600f to 960f, 1200f to 800f)) for (p in paths) {
            val d = desk(); p.forEach { d.tap(it) }
            val s = d.scene(w = w, h = h)
            for (l in s.layers) for (n in l.nodes) if (n is Words) {
                val wide = Widths.width(n.text, n.size, n.bold)
                val x = when (n.align) { Align.LEFT -> n.x; Align.CENTER -> n.x - wide / 2; Align.RIGHT -> n.x - wide }
                check(x >= 0 && x + wide <= w + .5f) { "\"${n.text}\" at ${w}x$h in $p" }
                if (l !== s.scroll) check(n.y - n.size / 2 >= 0 && n.y + n.size / 2 <= h) { "\"${n.text}\" is cut at ${w}x$h in $p" }
            }
        }
    }
    test("every control is at least 44 high and has a name") {
        for (p in listOf(listOf(), listOf("Past"), listOf("Past", "Month"), listOf("Settings"), listOf("Open today in detail", "Chemistry"))) {
            val d = desk(); p.forEach { d.tap(it) }
            for (t in d.scene().layers.flatMap { it.taps }) check(t.h >= 44f && t.w >= 44f) { "${t.label} is ${t.w}x${t.h}" }
        }
    }
    test("the export is a table, and labels cannot run as formulas") {
        val log = Log().put(Kind.WORK, "=1+1", t(17, 900), t(17, 1000)).put(Kind.SELF, "a, b", t(17, 1000), null)
        same("kind,label,start,end\nWork,'=1+1,2026-12-17T09:00+08:00,2026-12-17T10:00+08:00\nSelf,\"a, b\",2026-12-17T10:00+08:00,\n", Csv.of(log, emptyList(), ZONE))
    }
}
