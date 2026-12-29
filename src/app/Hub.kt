package com.khoryz666.waypoint

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.khoryz666.waypoint.core.*
import java.time.ZoneId

/** The one place where the app, the service and the widgets meet. Lives on the main thread. */
class Hub : Application(), Host {
    lateinit var app: App
        private set
    lateinit var db: Db
        private set
    var activity: MainActivity? = null
    val main = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        db = Db(this)
        app = App(db.load(), this, { ZoneId.systemDefault() }, { System.currentTimeMillis() })
        Notes.channels(this)
        BackupJob.keep(this, app.state.backup)
        if (app.state.welcomed) Beat.start(this)
    }

    /** Widgets and the card carry colors and drawings made in the old theme. */
    override fun onConfigurationChanged(config: android.content.res.Configuration) {
        super.onConfigurationChanged(config)
        show()
    }

    override fun changed(old: State, new: State) {
        db.save(old, new)
        if (old.log !== new.log || old.prefs != new.prefs || old.tinyEnd != new.tinyEnd || old.welcomed != new.welcomed) show()
        if (old.welcomed != new.welcomed) Beat.start(this)
        if (old.backup.nightly != new.backup.nightly || old.backup.account != new.backup.account) BackupJob.plan(this, new.backup)
        if (old.log !== new.log && app.night == null) Notes.clearNight(this)
        // A reminder about what runs is wrong once something else runs.
        if (old.log.running?.kind != new.log.running?.kind) Notes.clear(this, Notes.SPEAK)
        activity?.redraw()
    }

    /** Brings everything outside the app up to date. */
    fun show() {
        // Widgets also before the first run is done, so a deleted history leaves none behind.
        Widgets.update(this)
        if (!app.state.welcomed) return
        Notes.now(this)
        Beat.alarm(this)
    }

    /** One look around: what was used, whether it was night, and whether to speak up. */
    fun beat() {
        if (!app.state.welcomed) return
        var since: Long? = null
        if (hasAccess) {
            // A whole day is only needed until the night is found.
            val nightKnown = app.now - app.state.said.night < 16 * HOUR
            val uses = Phone.uses(this, app.now, if (nightKnown) 6 * HOUR else 24 * HOUR)
            val picked = app.state.apps.filter { it.picked }.map { it.id }.toSet()
            since = Uses.scrollingSince(uses, picked)
            app.read(uses)
            if (app.guessNight(uses.map { it.start..it.end })) Notes.night(this)
        }
        while (true) Notes.speak(this, app.notice(since) ?: break)
        show()
        activity?.redraw()
    }

    override val hasAccess: Boolean get() = Phone.hasAccess(this)
    override val version: String get() = packageManager.getPackageInfo(packageName, 0).versionName ?: ""
    override fun pickTime(minute: Int, done: (Int) -> Unit) { activity?.pickTime(minute, done) }
    override fun askText(title: String, done: (String) -> Unit) { activity?.askText(title, done) }
    override fun confirm(title: String, text: String, button: String, done: () -> Unit) { activity?.confirm(title, text, button, done) }
    override fun askAccess() { activity?.askAccess() }
    override fun signIn() { activity?.chooseAccount() }
    override fun export() { activity?.chooseExport() }
    override fun backUp() = Drive.backUp(this, activity) {}
    override fun restore() = Drive.restore(this, activity)
    override fun deleteAll() {
        app.set(State())
        (getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).clearApplicationUserData()
    }

    fun open(): Intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

val Context.hub: Hub get() = applicationContext as Hub
