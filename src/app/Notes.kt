package com.khoryz666.waypoint

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.graphics.drawable.Icon
import android.text.format.DateFormat
import android.view.View
import android.widget.RemoteViews
import com.khoryz666.waypoint.core.*
import com.khoryz666.waypoint.core.ui.Say

/** Everything Waypoint says outside the app. */
object Notes {
    const val NOW = 1
    const val SPEAK = 2
    private const val NIGHT = 3

    private fun manager(c: Context) = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    fun say(c: Context) = Say(c.hub.app.zone(), DateFormat.is24HourFormat(c))

    fun channels(c: Context) {
        fun channel(id: String, name: String, level: Int) = manager(c).createNotificationChannel(NotificationChannel(id, name, level))
        // Not low: Android hides low ones on the lock screen. Still makes no sound.
        manager(c).deleteNotificationChannel("now")
        manager(c).createNotificationChannel(NotificationChannel("card", "Running now", NotificationManager.IMPORTANCE_DEFAULT).apply {
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        })
        channel("nudge", "Scroll nudge", NotificationManager.IMPORTANCE_HIGH)
        channel("ten", "10 minutes done", NotificationManager.IMPORTANCE_HIGH)
        channel("quiet", "Quiet reminders", NotificationManager.IMPORTANCE_LOW)
    }

    private fun base(c: Context, channel: String, title: String, text: String?, open: String? = null) = Notification.Builder(c, channel)
        .setSmallIcon(R.drawable.ic_mark)
        .setColor(c.getColor(R.color.work))
        .setContentTitle(title)
        .setContentText(text)
        .setContentIntent(open(c, open))

    private fun open(c: Context, route: String?) = PendingIntent.getActivity(
        c, route.hashCode(), c.hub.open().apply { if (route != null) putExtra("open", route) },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun Notification.Builder.button(c: Context, text: String, go: PendingIntent) =
        addAction(Notification.Action.Builder(Icon.createWithResource(c, R.drawable.ic_mark), text, go).build())

    // The card that is always there

    private var shown: Any? = null

    fun now(c: Context) {
        val app = c.hub.app
        val run = app.state.log.running
        val key = listOf(run?.kind, run?.label, app.state.tinyEnd, app.now / MINUTE, app.state.log.sessions.size, c.resources.configuration.uiMode)
        if (key == shown) return
        shown = key
        manager(c).notify(NOW, build(c))
    }

    fun build(c: Context): Notification {
        val app = c.hub.app
        val say = say(c)
        val run = app.state.log.running
        val days = app.days()
        val tiny = app.state.tinyEnd
        val title = when {
            run == null -> "Not timed"
            tiny != null -> "${run.kind.title} ${(tiny - app.now).coerceAtLeast(0).let { (it + MINUTE - 1) / MINUTE }}m left"
            else -> "${run.kind.title} ${say.length(app.now - run.start)}"
        }
        val text = if (run == null) "Counts as Self" else run.label
        val work = days.totals(days.today).of(Kind.WORK)
        val big = RemoteViews(c.packageName, R.layout.note)
        big.setTextViewText(R.id.title, title)
        big.setTextViewText(R.id.text, text ?: "")
        big.setViewVisibility(R.id.text, if (text == null) View.GONE else View.VISIBLE)
        big.setImageViewBitmap(R.id.strip, Paint.strip(c, days, 900, 66, 20f))
        val b = base(c, "card", title, text)
            .setSubText("${say.length(work)} work today")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_STATUS)
            .setCustomBigContentView(big)
            .setStyle(Notification.DecoratedCustomViewStyle())
        if (run != null) b.button(c, "Stop", Act.intent(c, Act.STOP))
        for (k in listOf(Kind.WORK, Kind.SELF, Kind.SLEEP)) if (k != run?.kind) b.button(c, k.title, Act.intent(c, k.name))
        return b.build()
    }

    // The ones that appear when needed

    fun speak(c: Context, n: Notice) {
        val app = c.hub.app
        fun post(channel: String, title: String, text: String, vararg buttons: Pair<String, String>, open: String? = null, minutes: Int = 0) {
            val b = base(c, channel, title, text, open).setAutoCancel(true).setCategory(Notification.CATEGORY_REMINDER)
            // Saying yes to a nudge also puts the scrolled app away.
            for ((label, act) in buttons) b.button(c, label, if (channel == "nudge" && act != Act.LATER) Go.intent(c, act, SPEAK) else Act.intent(c, act, SPEAK))
            if (minutes > 0) b.setTimeoutAfter(minutes * MINUTE)
            manager(c).notify(SPEAK, b.build())
        }
        val nudge = app.state.prefs.nudge
        when (n) {
            Notice.SCROLL -> post("nudge", "$nudge minutes gone", "Trade it for 10 of work?", "Work 10 min" to Act.TEN, "Not now" to Act.LATER, minutes = 10)
            Notice.SCROLL_AGAIN -> post("nudge", "${nudge * 3} minutes gone", "Last nudge for 2 hours.", "Work 10 min" to Act.TEN, "Not now" to Act.LATER, minutes = 10)
            Notice.SCROLL_BED -> post("nudge", "It is ${say(c).clock(app.now)}", "Sleep beats one more scroll.", "Sleep" to Act.SLEEP, "Not now" to Act.LATER, minutes = 10)
            Notice.TINY -> if (app.state.log.running?.kind == Kind.SELF) post("ten", "Rest is over", "Ready again?", "Work" to Act.WORK, "Stay" to Act.KEEP)
            else post("ten", "10 minutes done", "You already started. Stay?", "Keep going" to Act.KEEP, "Stop" to Act.STOP)
            Notice.LONG -> post("quiet", "${app.state.prefs.long} minutes straight", "Take 10 away from the desk.", "Rest 10 min" to Act.REST, "Keep going" to Act.LATER)
            Notice.BED -> post("quiet", "Bedtime", "Work is still running.", "Sleep" to Act.SLEEP, "Keep going" to Act.LATER)
            Notice.WEEK -> {
                val p = Stats(app.days()).period(Span.WEEK, 0)
                val ahead = p.ahead
                val text = if (ahead != null && ahead >= MINUTE) "${say(c).length(ahead)} ahead of last week." else "See how the week went."
                post("quiet", "${say(c).length(p.total.of(Kind.WORK))} work this week", text, open = "week")
            }
        }
    }

    fun night(c: Context) {
        val s = c.hub.app.night ?: return
        val say = say(c)
        val b = base(c, "quiet", "Slept ${say.length(s.end!! - s.start)}", "${say.clock(s.start)} to ${say.clock(s.end!!)}. Is this right?")
            .setAutoCancel(true)
            .button(c, "Yes", Act.intent(c, Act.YES, NIGHT))
            .button(c, "Fix", open(c, "night"))
        manager(c).notify(NIGHT, b.build())
    }

    fun clear(c: Context, id: Int) = manager(c).cancel(id)
    fun clearNight(c: Context) = clear(c, NIGHT)
}
