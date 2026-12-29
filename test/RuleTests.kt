import Check.same
import Check.test
import com.khoryz666.waypoint.core.*

fun ruleTests() {
    val sleep = s(Kind.SLEEP, t(16, 2300), t(17, 700))
    fun notices(now: Long, work: Long? = null, said: Said = Said(), tiny: Long? = null, prefs: Prefs = Prefs()) =
        Notices(Days(Log(listOfNotNull(sleep, work?.let { s(Kind.WORK, it, null) })), ZONE, now), prefs, said, tiny)

    test("the nudge comes at 10 minutes, again at 30, then waits 2 hours") {
        val since = t(17, 1500)
        same(null, notices(t(17, 1509)).due(since))
        val (a, said1) = notices(t(17, 1510)).due(since)!!
        same(Notice.SCROLL, a)
        same(null, notices(t(17, 1520), said = said1).due(since))
        val (b, said2) = notices(t(17, 1530), said = said1).due(since)!!
        same(Notice.SCROLL_AGAIN, b)
        same(null, notices(t(17, 1600), said = said2).due(since))
        same(null, notices(t(17, 1700), said = said2).due(t(17, 1640)), "new stretch, still quiet")
        same(Notice.SCROLL, notices(t(17, 1745), said = said2).due(t(17, 1730))!!.first, "quiet time is over")
    }
    test("near bedtime the nudge says sleep") {
        same(Notice.SCROLL_BED, notices(t(17, 2310)).due(t(17, 2255))!!.first)
        same(Notice.SCROLL_BED, notices(t(18, 130)).due(t(18, 100))!!.first, "past midnight")
    }
    test("a bedtime after midnight belongs to the same day") {
        val p = Prefs(bed = 60)
        same(null, notices(t(17, 2330), work = t(17, 2300), prefs = p).due(null))
        same(Notice.BED, notices(t(18, 101), work = t(18, 30), prefs = p).due(null)!!.first)
    }
    test("bedtime speaks once, and only to work") {
        same(null, notices(t(17, 2301)).due(null))
        val (n, said) = notices(t(17, 2301), work = t(17, 2230)).due(null)!!
        same(Notice.BED, n)
        same(null, notices(t(17, 2330), work = t(17, 2230), said = said).due(null))
    }
    test("long work speaks once per session") {
        val (n, said) = notices(t(17, 1030), work = t(17, 900)).due(null)!!
        same(Notice.LONG, n)
        same(null, notices(t(17, 1200), work = t(17, 900), said = said).due(null))
        same(null, notices(t(17, 1200), work = t(17, 900), prefs = Prefs(long = 0)).due(null), "off")
    }
    test("the week closes on Sunday evening, once") {
        same(null, notices(t(20, 1959)).due(null))
        val (n, said) = notices(t(20, 2001)).due(null)!!
        same(Notice.WEEK, n)
        same(null, notices(t(20, 2100), said = said).due(null))
    }
    test("the ten minutes end on time") {
        same(t(17, 910), notices(t(17, 905), work = t(17, 900), tiny = t(17, 910)).next())
        same(Notice.TINY, notices(t(17, 910), work = t(17, 900), tiny = t(17, 910)).due(null)!!.first)
    }

    fun use(a: Long, b: Long) = a..b
    test("a night is found, past a look at the clock") {
        val n = Night.find(listOf(use(t(16, 2200), t(16, 2340)), use(t(17, 310), t(17, 310) + 20_000), use(t(17, 710), t(17, 730))), t(17, 730), ZONE)
        same(t(16, 2340)..t(17, 710), n)
    }
    test("a late night is found too") {
        same(t(17, 400)..t(17, 1230), Night.find(listOf(use(t(17, 100), t(17, 400)), use(t(17, 1230), t(17, 1300))), t(17, 1300), ZONE))
    }
    test("a phone left alone in the afternoon is not sleep") {
        same(null, Night.find(listOf(use(t(17, 900), t(17, 1200)), use(t(17, 1800), t(17, 1830))), t(17, 1830), ZONE))
    }

    test("the week is compared up to the same point") {
        // Both weeks: wake at 7, work 9 to 12 every day. Now is Thursday 10:30.
        val log = Log((7..17).flatMap { d ->
            listOfNotNull(s(Kind.SLEEP, t(d - 1, 2300), t(d, 700)), s(Kind.WORK, t(d, 900), if (d == 17) null else t(d, 1200), "Maths"))
        })
        val p = Stats(Days(log, ZONE, t(17, 1030))).period(Span.WEEK, 0)
        same(10L * 60 + 30, m(p.total.of(Kind.WORK)))
        same(0L, m(p.ahead!!))
        same(listOf("Maths"), p.labels.map { it.first })
        same(true, p.bestHour in 9..10)
        same(null, Stats(Days(log, ZONE, t(17, 1030))).period(Span.WEEK, 1).ahead, "nothing before it")
    }
    test("ten years stay fast") {
        val list = ArrayList<Session>()
        var at = t(1, 0) - 3650L * 24 * HOUR
        while (at < t(17, 0)) {
            list += s(Kind.SLEEP, at - HOUR, at + 7 * HOUR)
            for (h in 8..20) list += s(if (h % 2 == 0) Kind.WORK else Kind.SELF, at + h * HOUR, at + h * HOUR + 50 * MINUTE, "x$h")
            at += 24 * HOUR
        }
        val log = Log(list)
        val began = System.nanoTime()
        Stats(Days(log, ZONE, t(17, 900))).period(Span.YEAR, 0)
        val ms = (System.nanoTime() - began) / 1_000_000
        check(ms < 3000) { "a year took $ms ms" }
    }

    test("app events become stretches") {
        val e = listOf(
            Seen(t(17, 900), Seen.Type.OPEN, "a"), Seen(t(17, 905), Seen.Type.OPEN, "b"), Seen(t(17, 905), Seen.Type.CLOSE, "a"),
            Seen(t(17, 910), Seen.Type.DARK), Seen(t(17, 920), Seen.Type.OPEN, "a"),
        )
        val u = Uses.of(e, t(17, 925))
        same(listOf("a" to 5L, "b" to 5L, "a" to 5L), u.map { it.app to m(it.end - it.start) })
        same(t(17, 920), Uses.scrollingSince(u, setOf("a")))
        same(null, Uses.scrollingSince(u, setOf("b")))
    }
    test("a second page of the same app does not end it") {
        val e = listOf(900 to 1, 901 to 2, 901 to 1, 901 to 23).mapNotNull { (at, event) -> Seen.Type.of(event)?.let { Seen(t(17, at), it, "a") } }
        val u = Uses.of(e, t(17, 921))
        same(21L, u.sumOf { m(it.end - it.start) })
        same(t(17, 900), Uses.scrollingSince(u, setOf("a")))
    }
    test("a quick look elsewhere does not restart the count") {
        val u = listOf(Use("a", t(17, 900), t(17, 906)), Use("chat", t(17, 906), t(17, 907)), Use("a", t(17, 907), t(17, 912), true))
        same(t(17, 900), Uses.scrollingSince(u, setOf("a")))
    }
    test("reading twice counts once, also while the app stays open") {
        val d = Desk(t(17, 1000), State(welcomed = true, apps = listOf(ScrollApp("a", "A", true))))
        d.app.read(listOf(Use("a", t(17, 950), t(17, 1000), true)))
        d.now = t(17, 1010)
        d.app.read(listOf(Use("a", t(17, 950), t(17, 1010), true)))
        d.app.read(listOf(Use("a", t(17, 950), t(17, 1010), true)))
        same(listOf(20L), d.app.state.log.scrolls.map { m(it.end - it.start) })
    }
    test("an app that only flashes past while switching is not scrolling") {
        val d = Desk(t(17, 1000), State(welcomed = true, apps = listOf(ScrollApp("a", "A", true))))
        d.app.read(listOf(Use("a", t(17, 950), t(17, 950) + 300)))
        same(0, d.app.state.log.scrolls.size)
    }
}
