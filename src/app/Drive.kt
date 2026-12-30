package com.khoryz666.waypoint

import android.accounts.Account
import android.accounts.AccountManager
import android.accounts.AuthenticatorException
import android.accounts.OperationCanceledException
import android.app.Activity
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.khoryz666.waypoint.core.*
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.util.concurrent.Executors
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Backups in the hidden app folder of the person's own Google Drive. Each file is the whole
 * database, so every backup holds the full history. Files are named after the phone and the day.
 */
object Drive {
    private const val SCOPE = "oauth2:https://www.googleapis.com/auth/drive.appdata"
    private const val API = "https://www.googleapis.com"
    private const val KEEP = 7
    private val worker = Executors.newSingleThreadExecutor()

    private class Trouble(val say: String) : Exception(say)

    // What the screens call

    /** After choosing an account: look for an older history before saving a new one over it. */
    fun begin(hub: Hub, activity: MainActivity, name: String) = work(hub, "Looking") {
        val copies = copies(Link(hub, name, activity))
        val found = copies.firstOrNull { it.phone != phone(hub) }
        hub.main.post {
            hub.app.set(hub.app.state.copy(backup = hub.app.state.backup.copy(account = name, nightly = true, error = null)))
            if (found != null && hub.app.state.backup.last == 0L) {
                hub.confirm("Bring back your history?", "Saved on ${day(hub, found.made)}. It replaces what is on this phone.", "Restore") { restore(hub, hub.activity, found) }
            } else if (hub.app.state.log != Log()) {
                backUp(hub, hub.activity) {}
            }
        }
    }

    fun backUp(hub: Hub, activity: Activity?, done: (Boolean) -> Unit) {
        val account = hub.app.state.backup.account
        // An empty history must never push out a full one.
        if (account == null || hub.app.state.log == Log()) { done(true); return }
        // Own files per run: the nightly job and Back up now may overlap.
        val copy = File.createTempFile("backup", ".db", hub.cacheDir)
        val zip = File(copy.path + ".gz")
        hub.db.copyTo(copy)
        work(hub, "Saving", { done(false) }) {
            try {
                val link = Link(hub, account, activity)
                GZIPOutputStream(zip.outputStream()).use { out -> copy.inputStream().use { it.copyTo(out) } }
                val phone = phone(hub)
                val name = "waypoint_${phone}_${Instant.now()}.db.gz"
                upload(link, name, zip)
                copies(link).filter { it.phone == phone }.drop(KEEP).forEach { link.call("DELETE", "/drive/v3/files/${encodeId(it.id)}") }
            } finally {
                copy.delete(); zip.delete()
            }
            hub.main.post {
                hub.app.set(hub.app.state.copy(backup = hub.app.state.backup.copy(last = System.currentTimeMillis(), error = null)))
                done(true)
            }
        }
    }

    private fun day(hub: Hub, t: Long) = Instant.ofEpochMilli(t).atZone(hub.app.zone()).let { d -> "${d.dayOfMonth} ${d.month.name.lowercase().replaceFirstChar { it.uppercase() }} ${d.year}" }

    /** Without a [pick] it asks which phone's copy, when there is more than one phone. */
    fun restore(hub: Hub, activity: Activity?, pick: Copy? = null) {
        val account = hub.app.state.backup.account ?: return
        work(hub, "Restoring") {
            val link = Link(hub, account, activity)
            val all = if (pick != null) listOf(pick) else copies(link).newest(phone(hub))
            if (all.size > 1) {
                val names = all.map { "${if (it.phone == phone(hub)) "This phone" else "Other phone or install"}, ${day(hub, it.made)}, ${Notes.say(hub).clock(it.made)}" }
                hub.main.post { hub.activity?.choose("Restore which copy?", names) { restore(hub, hub.activity, all[it]) } }
                return@work
            }
            val from = all.firstOrNull() ?: throw Trouble("No backup found in this account.")
            val file = File(hub.cacheDir, "restore.db")
            link.open("GET", "/drive/v3/files/${encodeId(from.id)}?alt=media") { c -> GZIPInputStream(c.inputStream).use { i -> file.outputStream().use { i.copyTo(it) } } }
            val state = try { Db.open(file) } catch (e: IllegalStateException) { throw Trouble(e.message ?: "This backup is damaged.") } finally { file.delete() }
            hub.main.post {
                val now = hub.app.state
                // A timer that ran when the copy was made has long ended.
                val log = state.log.running?.let { state.log.switch(null, null, maxOf(it.start + MINUTE, state.readUntil)) } ?: state.log
                // App use since the backup can still be read from this phone, but only once.
                hub.app.set(state.copy(log = log, tinyEnd = null, backup = now.backup.copy(error = null), welcomed = true, readUntil = maxOf(state.readUntil, now.readUntil), apps = merge(state.apps, now.apps)))
                hub.app.go(Route.Today)
                hub.app.say("Welcome back")
                hub.beat()
            }
        }
    }

    /** Choices from the backup win. Apps only on this phone stay. */
    private fun merge(old: List<ScrollApp>, here: List<ScrollApp>) = old + here.filter { h -> old.none { it.id == h.id } }

    private fun work(hub: Hub, busy: String, failed: () -> Unit = {}, body: () -> Unit) {
        hub.app.busy = busy
        hub.activity?.redraw()
        worker.execute {
            val error = try { body(); null } catch (e: OperationCanceledException) { "Not signed in." } catch (e: Trouble) { e.say }
            catch (e: AuthenticatorException) { "Google refused the sign-in." }
            catch (e: IOException) { "No connection. It will try again." } catch (e: Exception) { "Something went wrong. Try again." }
            hub.main.post {
                hub.app.busy = null
                if (error != null) {
                    if (hub.app.state.backup.account != null) hub.app.set(hub.app.state.copy(backup = hub.app.state.backup.copy(error = error)))
                    else hub.app.say(error)
                    failed()
                }
                hub.activity?.redraw()
            }
        }
    }

    /** A name for this phone that says nothing about it. */
    private fun phone(c: Context): String {
        val p = c.getSharedPreferences("phone", Context.MODE_PRIVATE)
        return p.getString("id", null) ?: java.util.UUID.randomUUID().toString().take(8).also { p.edit().putString("id", it).commit() }
    }

    // Talking to Drive

    private fun copies(link: Link): List<Copy> {
        val text = link.call("GET", "/drive/v3/files?spaces=appDataFolder&orderBy=createdTime%20desc&pageSize=200&fields=files(id,name,createdTime)")
        val list = JSONObject(text).getJSONArray("files")
        return (0 until list.length()).map { list.getJSONObject(it) }
            .map { Copy(it.getString("id"), it.getString("name"), Instant.parse(it.getString("createdTime")).toEpochMilli()) }
            .filter { it.name.startsWith("waypoint_") }
    }

    private fun encodeId(id: String) = URLEncoder.encode(id, "UTF-8")

    private fun upload(link: Link, name: String, file: File) {
        val edge = "waypoint-part"
        val head = ("--$edge\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n" +
            JSONObject().put("name", name).put("parents", org.json.JSONArray().put("appDataFolder")) +
            "\r\n--$edge\r\nContent-Type: application/gzip\r\n\r\n").toByteArray(Charsets.UTF_8)
        val tail = "\r\n--$edge--\r\n".toByteArray(Charsets.UTF_8)
        link.open("POST", "/upload/drive/v3/files?uploadType=multipart", { c ->
            c.setRequestProperty("Content-Type", "multipart/related; boundary=$edge")
            c.doOutput = true
            c.setFixedLengthStreamingMode(head.size.toLong() + file.length() + tail.size.toLong())
            c.outputStream.use { o -> o.write(head); file.inputStream().use { it.copyTo(o) }; o.write(tail) }
        }) { it.inputStream.readBytes() }
    }

    /** Signed requests for one account. With an [activity], Google may ask for consent. */
    private class Link(private val c: Context, name: String, private val activity: Activity?) {
        private val account = Account(name, "com.google")
        private val accounts = AccountManager.get(c)

        private fun token(): String {
            val ask = if (activity != null) accounts.getAuthToken(account, SCOPE, null, activity, null, null)
            else @Suppress("DEPRECATION") accounts.getAuthToken(account, SCOPE, null, false, null, null)
            return ask.result.getString(AccountManager.KEY_AUTHTOKEN) ?: throw Trouble("Tap Back up now to sign in.")
        }

        fun call(method: String, path: String): String = open(method, path) { if (it.responseCode == 204) "" else it.inputStream.readBytes().toString(Charsets.UTF_8) }

        fun <T> open(method: String, path: String, send: (HttpURLConnection) -> Unit = {}, read: (HttpURLConnection) -> T): T {
            repeat(2) { attempt ->
                val token = token()
                val link = URL(API + path).openConnection() as HttpURLConnection
                try {
                    link.requestMethod = method
                    link.connectTimeout = 15_000
                    link.readTimeout = 60_000
                    link.setRequestProperty("Authorization", "Bearer $token")
                    send(link)
                    val code = link.responseCode
                    if (code in 200..299) return read(link)
                    // An old token: throw it away and ask once more.
                    if (code == 401 && attempt == 0) accounts.invalidateAuthToken("com.google", token)
                    else throw Trouble(if (code == 403) "Drive said no. Check your storage." else "Drive answered $code. Try again later.")
                } finally {
                    link.disconnect()
                }
            }
            throw Trouble("Tap Back up now to sign in.")
        }
    }
}

/** Once a day, when there is a connection. */
class BackupJob : JobService() {
    override fun onStartJob(p: JobParameters): Boolean {
        Drive.backUp(hub, null) { ok -> jobFinished(p, !ok) }
        return true
    }

    override fun onStopJob(p: JobParameters) = true

    companion object {
        private fun jobs(c: Context) = c.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler

        /** Android drops the job when the app is force stopped. Planning one that is still there would put it off. */
        fun keep(c: Context, b: Backup) { if (jobs(c).getPendingJob(1) == null) plan(c, b) }

        fun plan(c: Context, b: Backup) {
            val jobs = jobs(c)
            if (!b.nightly || b.account == null) { jobs.cancel(1); return }
            jobs.schedule(
                JobInfo.Builder(1, ComponentName(c, BackupJob::class.java))
                    .setPeriodic(24 * HOUR).setPersisted(true).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build(),
            )
        }
    }
}
