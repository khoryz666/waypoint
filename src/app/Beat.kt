package com.khoryz666.waypoint

import android.app.Activity
import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import com.khoryz666.waypoint.core.Kind

/** Looks around every half minute while the screen is on. It sleeps when the screen is off. */
class Beat : Service() {
    private val tick = object : Runnable {
        override fun run() {
            hub.beat()
            val tiny = hub.app.state.tinyEnd
            val wait = if (tiny != null) (tiny - hub.app.now).coerceIn(500, EVERY) else EVERY
            if (power.isInteractive || lock.isHeld) hub.main.postDelayed(this, wait)
            hold()
        }
    }
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = again()
    }
    private lateinit var power: PowerManager
    private lateinit var lock: PowerManager.WakeLock

    override fun onCreate() {
        super.onCreate()
        power = getSystemService(POWER_SERVICE) as PowerManager
        lock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "waypoint:ten").apply { setReferenceCounted(false) }
        registerReceiver(screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
        })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
        try {
            startForeground(Notes.NOW, Notes.build(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_MANIFEST)
        } catch (e: RuntimeException) {
            // Android may refuse after it restarted the service by itself. The card stays as a plain
            // notification, and a tap on it starts the service again.
            hub.show()
            stopSelf()
            return START_NOT_STICKY
        }
        again()
        return START_STICKY
    }

    private fun again() {
        hub.main.removeCallbacks(tick)
        hold()
        hub.main.post(tick)
    }

    /** The ten minutes must end on time, so the phone stays awake for them. */
    private fun hold() {
        val tiny = hub.app.state.tinyEnd
        if (tiny != null) lock.acquire((tiny - hub.app.now).coerceAtLeast(0) + 10_000) else if (lock.isHeld) lock.release()
    }

    override fun onDestroy() {
        hub.main.removeCallbacks(tick)
        unregisterReceiver(screen)
        if (lock.isHeld) lock.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val EVERY = 30_000L

        fun start(c: Context) {
            if (!c.hub.app.state.welcomed) return
            try { c.startForegroundService(Intent(c, Beat::class.java)) } catch (e: IllegalStateException) { /* Not allowed from the background right now. */ }
        }

        /** Wakes up for a reminder while the screen is off. A few minutes late is fine. */
        fun alarm(c: Context) {
            val alarms = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val go = Act.intent(c, Act.LOOK)
            val at = c.hub.app.nextAlarm()
            if (at == null) alarms.cancel(go) else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, go)
        }
    }
}

/** Every button outside the app ends up here. */
class Act : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) = run(c, i)

    companion object {
        fun run(c: Context, i: Intent) {
            val app = c.hub.app
            when (val a = i.action) {
                WORK, SELF, SLEEP -> app.start(Kind.valueOf(a))
                TOGGLE -> app.tap(Kind.WORK)
                STOP -> app.stop()
                TEN -> app.tiny()
                REST -> app.tiny(Kind.SELF)
                KEEP -> app.keepGoing()
                YES -> app.confirmNight()
                LOOK -> c.hub.beat()
            }
            if (i.hasExtra("note")) Notes.clear(c, i.getIntExtra("note", 0))
            // Also after a reboot or an update.
            Beat.start(c)
        }

        const val WORK = "WORK"
        const val SELF = "SELF"
        const val SLEEP = "SLEEP"
        const val TOGGLE = "TOGGLE"
        const val STOP = "STOP"
        const val TEN = "TEN"
        const val REST = "REST"
        const val KEEP = "KEEP"
        const val YES = "YES"
        const val LATER = "LATER"
        const val LOOK = "LOOK"

        fun intent(c: Context, action: String, note: Int? = null): PendingIntent = PendingIntent.getBroadcast(
            c, (note ?: 0) * 100 + action.hashCode() % 97,
            Intent(c, Act::class.java).setAction(action).apply { if (note != null) putExtra("note", note) },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

/** A nudge taken: does it, then leaves the app that was scrolled. An activity, because only those close the shade. */
class Go : Activity() {
    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        Act.run(this, intent)
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    companion object {
        fun intent(c: Context, action: String, note: Int): PendingIntent = PendingIntent.getActivity(
            c, note * 100 + action.hashCode() % 97,
            Intent(c, Go::class.java).setAction(action).putExtra("note", note).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
