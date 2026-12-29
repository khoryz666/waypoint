import Check.same
import Check.test
import com.khoryz666.waypoint.core.*
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

val ZONE: ZoneId = ZoneId.of("Asia/Kuala_Lumpur")
val THU: LocalDate = LocalDate.of(2026, 12, 17)
/** Minutes are written as hhmm. */
fun t(day: Int, hhmm: Int): Long =
    LocalDateTime.of(2026, 12, day, hhmm / 100, hhmm % 100).atZone(ZONE).toInstant().toEpochMilli()
fun s(kind: Kind, from: Long, to: Long?, label: String? = null) = Session(from, kind, label, from, to)
fun m(ms: Long) = ms / MINUTE

fun logTests() {
    val work = Log().switch(Kind.WORK, "Maths", t(17, 900))

    test("switching ends the last session") {
        val log = work.switch(Kind.SELF, null, t(17, 1000))
        same(listOf(Kind.WORK to t(17, 1000), Kind.SELF to null), log.sessions.map { it.kind to it.end })
    }
    test("a slip under a minute leaves nothing") {
        same(0, work.switch(null, null, t(17, 900) + 30_000).sessions.size)
    }
    test("erasing the middle keeps both sides") {
        val log = Log(listOf(s(Kind.WORK, t(17, 900), t(17, 1200)))).erase(t(17, 1000), t(17, 1100))
        same(listOf(t(17, 900) to t(17, 1000), t(17, 1100) to t(17, 1200)), log.sessions.map { it.start to it.end })
        same(2, log.sessions.map { it.id }.toSet().size, "ids")
    }
    test("erasing inside a running session leaves it running") {
        val log = work.erase(t(17, 930), t(17, 1000))
        same(null, log.running!!.end)
        same(t(17, 1000), log.running!!.start)
    }
    test("equal neighbours become one") {
        val log = Log().put(Kind.WORK, "Maths", t(17, 900), t(17, 1000)).put(Kind.WORK, "Maths", t(17, 1000), t(17, 1100))
        same(1, log.sessions.size)
    }
    test("sessions never overlap, whatever is put") {
        var log = Log()
        val r = java.util.Random(7)
        repeat(400) {
            val a = t(10, 0) + r.nextInt(6000) * MINUTE
            log = log.put(Kind.entries[r.nextInt(3)], null, a, a + (1 + r.nextInt(300)) * MINUTE)
        }
        log.sessions.zipWithNext { a, b -> check(a.end!! <= b.start) { "$a overlaps $b" } }
        same(log.sessions.size, log.sessions.map { it.id }.toSet().size, "ids")
    }
    test("short gaps in scrolling close up") {
        val log = Log().addScrolls(listOf(Scroll(0, "a", t(17, 900), t(17, 910)), Scroll(0, "b", t(17, 911), t(17, 920)), Scroll(0, "a", t(17, 930), t(17, 940))))
        same(listOf(20L, 10L), log.scrolls.map { m(it.end - it.start) })
    }
}

fun dayTests() {
    test("scrolling after an edited stretch gets an id of its own") {
        val log = Log().addScrolls(listOf(Scroll(0, "a", t(17, 900), t(17, 1000)), Scroll(0, "a", t(17, 1200), t(17, 1210))))
            .eraseScrolls(t(17, 920), t(17, 930)).addScrolls(listOf(Scroll(0, "a", t(17, 1300), t(17, 1310))))
        same(4, log.scrolls.map { it.id }.toSet().size)
    }
    test("early sleep closes the day it began on") {
        val log = Log(listOf(s(Kind.SLEEP, t(16, 2300), t(17, 700)), s(Kind.SLEEP, t(17, 2200), t(18, 600))))
        val d = Days(log, ZONE, t(18, 900))
        same(t(17, 700), d.start(THU)); same(t(18, 600), d.end(THU))
        same(8L * 60, m(d.totals(THU).of(Kind.SLEEP)))
        same(THU.plusDays(1), d.today)
    }
    test("sleep after midnight still closes the day before") {
        val log = Log(listOf(s(Kind.SLEEP, t(17, 200), t(17, 1000)), s(Kind.SLEEP, t(18, 330), t(18, 1130))))
        val d = Days(log, ZONE, t(18, 1200))
        same(THU, d.dayOf(t(18, 100)), "1 am Friday")
        same(t(18, 1130), d.end(THU))
        same(8L * 60, m(d.totals(THU).of(Kind.SLEEP)))
        same(25L * 60 + 30, m(d.end(THU) - d.start(THU)), "a late night makes a long day")
    }
    test("a nap does not close the day") {
        val log = Log(listOf(s(Kind.SLEEP, t(16, 2300), t(17, 700)), s(Kind.SLEEP, t(17, 1300), t(17, 1700))))
        val d = Days(log, ZONE, t(17, 2000))
        same(t(17, 700), d.start(THU))
        same(4L * 60, m(d.totals(THU).of(Kind.SLEEP)))
    }
    test("the day does not end while asleep") {
        val d = Days(Log(listOf(s(Kind.SLEEP, t(17, 2300), null))), ZONE, t(18, 630))
        same(THU, d.today); same(t(18, 630), d.end(THU))
    }
    test("without any sleep the day turns at 4 am") {
        val d = Days(Log(), ZONE, t(18, 359))
        same(THU, d.today)
        same(THU.plusDays(1), Days(Log(), ZONE, t(18, 401)).today)
    }
    test("every minute is counted once") {
        val log = Log(
            listOf(s(Kind.SLEEP, t(16, 2300), t(17, 700)), s(Kind.WORK, t(17, 900), t(17, 1200), "Maths"), s(Kind.WORK, t(17, 1400), null)),
            listOf(Scroll(1, "a", t(17, 830), t(17, 930)), Scroll(2, "a", t(17, 1100), t(17, 1110)), Scroll(3, "a", t(17, 1450), t(17, 1530))),
        )
        val d = Days(log, ZONE, t(17, 1600))
        val b = d.blocks(THU)
        b.zipWithNext { x, y -> same(x.end, y.start, "gap") }
        same(d.end(THU) - d.start(THU), b.sumOf { it.length })
        same(1L * 60 + 50, m(d.totals(THU).of(Kind.SCROLL)))
        same(3L * 60 - 40 + 2 * 60 - 40, m(d.totals(THU).of(Kind.WORK)))
        same(1, b.count { it.running })
    }
    test("a day across a clock change keeps its real length") {
        val la = ZoneId.of("America/New_York")
        fun at(day: Int, h: Int) = LocalDateTime.of(2026, 11, day, h, 0).atZone(la).toInstant().toEpochMilli()
        val log = Log(listOf(s(Kind.SLEEP, at(30, 23) - 31 * 24 * HOUR, at(31 - 30, 7)), s(Kind.SLEEP, at(1, 23), at(2, 7))))
        val d = Days(log, la, at(2, 12))
        same(24L * 60, m(d.end(LocalDate.of(2026, 11, 1)) - d.start(LocalDate.of(2026, 11, 1))))
    }
}
