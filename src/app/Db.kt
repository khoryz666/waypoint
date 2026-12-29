package com.khoryz666.waypoint

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.khoryz666.waypoint.core.*
import java.io.File

const val DB_NAME = "waypoint5.db"
private const val VERSION = 2

/** The tables. tools/diagrams.py draws the ERD from this text. */
private val SCHEMA = """
CREATE TABLE label (
  id INTEGER PRIMARY KEY,
  kind TEXT NOT NULL,
  name TEXT NOT NULL,
  used_at INTEGER NOT NULL,
  UNIQUE (kind, name)
);
CREATE TABLE session (
  id INTEGER PRIMARY KEY,
  kind TEXT NOT NULL,
  label_id INTEGER REFERENCES label (id) ON DELETE SET NULL,
  start_at INTEGER NOT NULL,
  end_at INTEGER,
  guess INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE app (
  id TEXT PRIMARY KEY NOT NULL,
  name TEXT NOT NULL,
  picked INTEGER NOT NULL
);
CREATE TABLE scroll (
  id INTEGER PRIMARY KEY,
  app_id TEXT REFERENCES app (id) ON DELETE SET NULL,
  start_at INTEGER NOT NULL,
  end_at INTEGER NOT NULL
);
CREATE TABLE setting (
  key TEXT PRIMARY KEY NOT NULL,
  value TEXT NOT NULL
);
"""

/** Keeps [State] in SQLite. It is read once, and then only what changed is written. */
class Db(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, VERSION) {
    private val file: File = context.getDatabasePath(DB_NAME)

    override fun onConfigure(db: SQLiteDatabase) = db.setForeignKeyConstraintsEnabled(true)
    override fun onCreate(db: SQLiteDatabase) = SCHEMA.split(';').filter { it.isNotBlank() }.forEach { db.execSQL(it) }

    /** Version 1 wrote down every installed app. What [keptApps] leaves out goes. */
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = db.execSQL(
        "DELETE FROM app WHERE picked = 0 AND id NOT IN (${USUAL.joinToString { "'$it'" }}) AND id NOT IN (SELECT app_id FROM scroll WHERE app_id IS NOT NULL)",
    )

    fun load(): State = read(writableDatabase)

    fun save(old: State, new: State) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (old.apps !== new.apps || old.log.scrolls !== new.log.scrolls) {
                val was = HashMap<String, ScrollApp>()
                db.each("SELECT id, name, picked FROM app") { was[it.getString(0)] = ScrollApp(it.getString(0), it.getString(1), it.getInt(2) == 1) }
                for (a in new.keptApps()) if (a.id !in was) db.insertOrThrow("app", null, values("id" to a.id, "name" to a.name, "picked" to a.picked))
                // Not REPLACE: that would delete the row first and empty app_id in scroll.
                for (a in new.apps) was[a.id]?.let { if (it.name != a.name || it.picked != a.picked) db.update("app", values("name" to a.name, "picked" to a.picked), "id = ?", arrayOf(a.id)) }
            }
            if (old.labels !== new.labels) for (l in new.labels - old.labels.toSet()) {
                val key = arrayOf(l.kind.name, l.name)
                if (db.update("label", values("used_at" to l.used), "kind = ? AND name = ?", key) == 0) {
                    db.insertOrThrow("label", null, values("kind" to l.kind.name, "name" to l.name, "used_at" to l.used))
                }
            }
            if (old.log.sessions !== new.log.sessions) {
                val labels = HashMap<Pair<String, String>, Long>()
                db.each("SELECT id, kind, name FROM label") { labels[it.getString(1) to it.getString(2)] = it.getLong(0) }
                diff(db, "session", old.log.sessions, new.log.sessions, Session::id) { s ->
                    val label = s.label?.let { name ->
                        labels.getOrPut(s.kind.name to name) {
                            db.insertOrThrow("label", null, values("kind" to s.kind.name, "name" to name, "used_at" to s.start))
                        }
                    }
                    values("id" to s.id, "kind" to s.kind.name, "label_id" to label, "start_at" to s.start, "end_at" to s.end, "guess" to s.guess)
                }
            }
            if (old.log.scrolls !== new.log.scrolls) {
                val apps = new.apps.map { it.id }.toSet()
                diff(db, "scroll", old.log.scrolls, new.log.scrolls, Scroll::id) { s ->
                    values("id" to s.id, "app_id" to s.app.takeIf { it in apps }, "start_at" to s.start, "end_at" to s.end)
                }
            }
            val before = settings(old)
            for ((k, v) in settings(new)) {
                if (before[k] == v && k in before) continue
                if (v == null) db.delete("setting", "key = ?", arrayOf(k))
                else db.replaceOrThrow("setting", null, values("key" to k, "value" to v))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun <T> diff(db: SQLiteDatabase, table: String, old: List<T>, new: List<T>, id: (T) -> Long, row: (T) -> ContentValues) {
        val was = HashMap<Long, T>(old.size * 2)
        for (o in old) was[id(o)] = o
        for (n in new) if (was.remove(id(n)) != n) db.insertWithOnConflict(table, null, row(n), SQLiteDatabase.CONFLICT_REPLACE)
        for (gone in was.keys) db.delete(table, "id = ?", arrayOf("$gone"))
    }

    /** A copy that is safe to send away. */
    fun copyTo(target: File) {
        val db = writableDatabase
        db.each("PRAGMA wal_checkpoint(TRUNCATE)") {}
        db.beginTransaction()
        try { file.copyTo(target, overwrite = true) } finally { db.endTransaction() }
    }

    companion object {
        private fun settings(s: State): Map<String, String?> = mapOf(
            "nudge" to "${s.prefs.nudge}", "bed" to "${s.prefs.bed}", "long" to "${s.prefs.long}",
            "said_scroll" to "${s.said.scroll}", "said_quiet" to "${s.said.quietUntil}", "said_long" to "${s.said.long}",
            "said_bed" to "${s.said.bed}", "said_week" to "${s.said.week}", "said_night" to "${s.said.night}",
            "account" to s.backup.account, "nightly" to "${s.backup.nightly}", "backed_up" to "${s.backup.last}", "backup_error" to s.backup.error,
            "tiny_end" to s.tinyEnd?.toString(), "read_until" to "${s.readUntil}", "welcomed" to "${s.welcomed}",
        )

        fun read(db: SQLiteDatabase): State {
            val set = HashMap<String, String>()
            db.each("SELECT key, value FROM setting") { set[it.getString(0)] = it.getString(1) }
            fun long(k: String, or: Long = 0) = set[k]?.toLongOrNull() ?: or
            val none = State()
            val sessions = ArrayList<Session>()
            db.each("SELECT s.id, s.kind, l.name, s.start_at, s.end_at, s.guess FROM session s LEFT JOIN label l ON l.id = s.label_id ORDER BY s.start_at") {
                sessions += Session(it.getLong(0), Kind.valueOf(it.getString(1)), it.getString(2), it.getLong(3), if (it.isNull(4)) null else it.getLong(4), it.getInt(5) == 1)
            }
            val scrolls = ArrayList<Scroll>()
            db.each("SELECT id, app_id, start_at, end_at FROM scroll ORDER BY start_at") {
                scrolls += Scroll(it.getLong(0), it.getString(1) ?: "", it.getLong(2), it.getLong(3))
            }
            val labels = ArrayList<Label>()
            db.each("SELECT kind, name, used_at FROM label") { labels += Label(Kind.valueOf(it.getString(0)), it.getString(1), it.getLong(2)) }
            val apps = ArrayList<ScrollApp>()
            db.each("SELECT id, name, picked FROM app ORDER BY rowid") { apps += ScrollApp(it.getString(0), it.getString(1), it.getInt(2) == 1) }
            return State(
                log = Log(sessions, scrolls), labels = labels, apps = apps,
                prefs = Prefs(long("nudge", none.prefs.nudge.toLong()).toInt(), long("bed", none.prefs.bed.toLong()).toInt(), long("long", none.prefs.long.toLong()).toInt()),
                said = Said(long("said_scroll"), long("said_quiet"), long("said_long"), long("said_bed"), long("said_week"), long("said_night")),
                backup = Backup(set["account"], set["nightly"] == "true", long("backed_up"), set["backup_error"]),
                tinyEnd = set["tiny_end"]?.toLongOrNull(), readUntil = long("read_until"), welcomed = set["welcomed"] == "true",
            )
        }

        /** Opens a backup. Fails when it is broken or from a newer Waypoint. */
        fun open(file: File): State {
            val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE)
            try {
                check(db.version in 1..VERSION) { "This backup needs a newer Waypoint." }
                check(db.isDatabaseIntegrityOk) { "This backup is damaged." }
                return read(db)
            } finally {
                db.close()
            }
        }
    }
}

private fun values(vararg pairs: Pair<String, Any?>) = ContentValues().apply {
    for ((k, v) in pairs) when (v) {
        null -> putNull(k)
        is Long -> put(k, v)
        is Boolean -> put(k, if (v) 1 else 0)
        else -> put(k, v.toString())
    }
}

private inline fun SQLiteDatabase.each(sql: String, row: (Cursor) -> Unit) = rawQuery(sql, null).use { while (it.moveToNext()) row(it) }
