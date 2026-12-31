package io.github.xtratter.appshelf

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteOpenHelper
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File

/**
 * Where the history is kept: the database history.db, only on this phone. The table «events» has the entries, «apps» every app as
 * the last look saw it. A look compares the phone with «apps» and not with the entries, so deleted entries do not come back.
 * What counts as an event is decided in [History].
 *
 * After EventLog.kt of Zero Apps (https://github.com/AbsoluteXYZero/ZeroApps), whose log comes from Installalogs
 * (https://github.com/seoulcodingcafe/Installalogs); both GPL-3.0-or-later.
 *
 * Reading and writing the entries uses the disk: not for the main thread. [has], [watch], [unwatch], [mark] and [ensure] do not.
 */
object HistoryStore {
    /** The daily look; the other numbers are in [Sync] and [LocalBackup]. */
    const val JOB_ID = 6
    private const val EVERY = 24 * 60 * 60 * 1000L

    /** When the last look was. */
    private const val LOOKED = "CREATE TABLE looked (id INTEGER PRIMARY KEY, time INTEGER NOT NULL)"

    private var helper: Helper? = null
    private val main = Handler(Looper.getMainLooper())

    private fun oldFile(ctx: Context) = File(ctx.filesDir, "history.json")

    private class Helper(private val ctx: Context) : SQLiteOpenHelper(ctx, "history.db", null, 2) {
        /** history.json is there but cannot be read. */
        var damaged = false

        /** Android calls this in a transaction: if history.json cannot be taken over, there is no database, and the next time tries again. */
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE events (id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT NOT NULL, pkg TEXT NOT NULL, label TEXT NOT NULL, " +
                "time INTEGER NOT NULL, noticed INTEGER NOT NULL, version TEXT NOT NULL, code INTEGER NOT NULL, " +
                "oldVersion TEXT NOT NULL, oldCode INTEGER NOT NULL, installer TEXT NOT NULL, initiator TEXT NOT NULL)")
            db.execSQL("CREATE INDEX events_pkg ON events (pkg, time)")
            db.execSQL("CREATE INDEX events_time ON events (time)")
            db.execSQL("CREATE TABLE apps (pkg TEXT PRIMARY KEY NOT NULL, label TEXT NOT NULL, version TEXT NOT NULL, code INTEGER NOT NULL, " +
                "installer TEXT NOT NULL, initiator TEXT NOT NULL, installed INTEGER NOT NULL, updated INTEGER NOT NULL)")
            db.execSQL(LOOKED)
            val file = oldFile(ctx)
            if (!file.exists()) return
            val text = file.readText()
            val old = try { History.parseOld(text) } catch (e: org.json.JSONException) { damaged = true; return }
            for (e in old.events) insert(db, e)
            for (a in old.known.values) put(db, a)
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) { if (oldVersion < 2) db.execSQL(LOOKED) }
    }

    private fun db(ctx: Context): SQLiteDatabase {
        val h = helper ?: Helper(ctx.applicationContext)
        val db = h.writableDatabase
        if (helper == null) {
            // only now, when the entries are safely in the database
            val old = oldFile(ctx)
            if (h.damaged) old.renameTo(File(old.path + ".damaged")) else old.delete()
            helper = h
        }
        return db
    }

    // ---------- rows ----------

    private fun values(e: History.Event) = ContentValues().apply {
        put("kind", e.kind.name); put("pkg", e.pkg); put("label", e.label)
        put("time", e.time); put("noticed", if (e.noticed) 1 else 0)
        put("version", e.version); put("code", e.code)
        put("oldVersion", e.oldVersion); put("oldCode", e.oldCode)
        put("installer", e.installer); put("initiator", e.initiator)
    }

    private fun insert(db: SQLiteDatabase, e: History.Event) { db.insertOrThrow("events", null, values(e)) }

    private fun put(db: SQLiteDatabase, a: AppInfo) {
        db.replaceOrThrow("apps", null, ContentValues().apply {
            put("pkg", a.pkg); put("label", a.label); put("version", a.versionName); put("code", a.versionCode)
            put("installer", a.installer); put("initiator", a.initiator)
            put("installed", a.firstInstall); put("updated", a.lastUpdate)
        })
    }

    private fun <T> Cursor.all(row: (Cursor) -> T): List<T> = use { c -> ArrayList<T>(c.count).apply { while (c.moveToNext()) add(row(c)) } }

    private const val EVENT = "SELECT id, kind, pkg, label, time, noticed, version, code, oldVersion, oldCode, installer, initiator FROM events "

    private fun event(c: Cursor) = History.Event(History.Kind.valueOf(c.getString(1)), c.getString(2), c.getString(3), c.getLong(4), c.getInt(5) == 1,
        c.getString(6), c.getLong(7), c.getString(8), c.getLong(9), c.getString(10), c.getString(11), c.getLong(0))

    private const val APP = "SELECT pkg, label, version, code, installer, initiator, installed, updated FROM apps "

    private fun app(c: Cursor) = AppInfo(c.getString(1), c.getString(0), c.getString(2), c.getLong(3), c.getString(4), c.getString(5), c.getLong(6), c.getLong(7))

    // ---------- reading ----------

    /** The entries since [from], the newest first. */
    @Synchronized
    fun events(ctx: Context, from: Long = 0): List<History.Event> =
        db(ctx).rawQuery(EVENT + "WHERE time >= ? ORDER BY time DESC, id DESC", arrayOf(from.toString())).all(::event)

    /** All entries of the app [pkg], the newest first. */
    @Synchronized
    fun of(ctx: Context, pkg: String): List<History.Event> =
        db(ctx).rawQuery(EVENT + "WHERE pkg = ? ORDER BY time DESC, id DESC", arrayOf(pkg)).all(::event)

    /** The packages that have entries; null — not read yet. */
    @Volatile private var pkgs: Set<String>? = null

    /** Is there anything about the app [pkg]? Does not read the disk; false until the first look after the start. */
    fun has(pkg: String): Boolean = pkgs?.contains(pkg) == true

    private fun remember(db: SQLiteDatabase) { pkgs = db.rawQuery("SELECT DISTINCT pkg FROM events", null).all { it.getString(0) }.toHashSet() }

    // ---------- open windows; only for the main thread ----------

    private val watchers = LinkedHashSet<() -> Unit>()
    fun watch(w: () -> Unit) { watchers += w }
    fun unwatch(w: () -> Unit) { watchers -= w }

    /** Tell the open windows that the entries have changed. */
    private fun changed() { main.post { for (w in watchers.toList()) w() } }

    // ---------- writing ----------

    /**
     * Compare the phone with the last look and write what has changed. [apps] is the list of all apps, if the caller has just read it.
     * If something goes wrong, nothing is written, and the next look finds the same changes.
     */
    fun look(ctx: Context, apps: List<AppInfo>? = null) {
        try {
            val all = apps ?: Apps.load(ctx, reuse = true)
            // without AppShelf itself the list is not complete, and what is missing was not uninstalled
            if (all.any { it.pkg == ctx.packageName }) compare(ctx, all)
        } catch (e: Exception) {
            Log.w("AppShelf", "history: the look failed", e)
        }
    }

    @Synchronized
    private fun compare(ctx: Context, all: List<AppInfo>) {
        val db = db(ctx)
        val byPkg = all.mapTo(HashSet()) { it.pkg }
        // apps on a card that is not there are not uninstalled: nothing is said about them until it is back
        val known = db.rawQuery(APP, null).all(::app).filter { it.pkg in byPkg || !isAway(ctx, it.pkg) }.associateBy { it.pkg }
        val gone = db.rawQuery("SELECT pkg, MAX(time) FROM events WHERE kind = ? GROUP BY pkg", arrayOf(History.Kind.UNINSTALLED.name))
            .all { it.getString(0) to it.getLong(1) }.toMap()
        val looked = db.rawQuery("SELECT time FROM looked", null).all { it.getLong(0) }.firstOrNull() ?: 0
        val now = System.currentTimeMillis()
        val found = History.find(known, all, gone, now, looked) { info(ctx, it)?.lastUpdateTime }
        if (pkgs == null) remember(db)
        db.beginTransaction()
        try {
            for (e in found.events) insert(db, e)
            for (a in found.changed) put(db, a)
            for (pkg in found.missing) db.delete("apps", "pkg = ?", arrayOf(pkg))
            db.replaceOrThrow("looked", null, ContentValues().apply { put("id", 1); put("time", now) })
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (found.events.isNotEmpty()) { remember(db); changed() }
        Log.d("AppShelf", "history: ${found.events.size} new entries, ${found.waiting} apps left for the next look, ${System.currentTimeMillis() - now} ms")
    }

    /** Android has said at [time] that the app [pkg] was uninstalled. */
    fun removed(ctx: Context, pkg: String, time: Long) {
        try { writeRemoved(ctx, pkg, time) } catch (e: Exception) { Log.w("AppShelf", "history: an uninstall was not written", e) }
    }

    @Synchronized
    private fun writeRemoved(ctx: Context, pkg: String, time: Long) {
        val db = db(ctx)
        val known = db.rawQuery(APP + "WHERE pkg = ?", arrayOf(pkg)).all(::app).firstOrNull()
        if (known == null && isSystem(ctx, pkg)) return
        val last = db.rawQuery(EVENT + "WHERE pkg = ? ORDER BY time DESC, id DESC LIMIT 1", arrayOf(pkg)).all(::event).firstOrNull()
        val e = History.removed(pkg, known, last, time, back = info(ctx, pkg)?.firstInstallTime ?: 0) ?: return
        db.beginTransaction()
        try {
            if (e.id > 0) db.update("events", values(e), "id = ?", arrayOf(e.id.toString())) else insert(db, e)
            db.delete("apps", "pkg = ?", arrayOf(pkg))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        remember(db)
        changed()
    }

    /** What the user has deleted since the app was started: packages, null — everything. */
    private val deleted = ArrayList<String?>()

    /** To be taken before lists are downloaded, for [add]. */
    @Synchronized
    fun mark(): Int = deleted.size

    /**
     * Add what older [lists] of this phone tell ([History.merge]), except what the user has deleted since the [mark]. Returns how many entries
     * are new or say more than before.
     */
    @Synchronized
    fun add(ctx: Context, lists: List<Snapshot>, mark: Int): Int {
        val db = db(ctx)
        val since = deleted.drop(mark)
        val found = if (null in since) emptyList() else History.fromVersions(lists).filter { it.pkg !in since }
        val events = History.merge(events(ctx), found, System.currentTimeMillis()) { info(ctx, it)?.firstInstallTime ?: if (isAway(ctx, it)) 0 else null }
        if (events.isEmpty()) return 0
        db.beginTransaction()
        try {
            for (e in events) if (e.id > 0) db.update("events", values(e), "id = ?", arrayOf(e.id.toString())) else insert(db, e)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        remember(db)
        changed()
        return events.size
    }

    /** Delete the entries of the app [pkg], or of all apps. False — they could not be deleted. */
    @Synchronized
    fun delete(ctx: Context, pkg: String? = null): Boolean = try {
        if (pkg == null) db(ctx).delete("events", null, null) else db(ctx).delete("events", "pkg = ?", arrayOf(pkg))
        deleted += pkg
        remember(db(ctx))
        changed()
        true
    } catch (e: SQLiteException) {
        Log.w("AppShelf", "history: not deleted", e)
        false
    }

    // ---------- the phone ----------

    private fun info(ctx: Context, pkg: String): PackageInfo? = try {
        ctx.packageManager.getPackageInfo(pkg, 0)
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    /**
     * Is the app [pkg] installed on a memory card that is not there now, or not yet after a reboot? Android does not list such apps, but it
     * remembers them (Android 8 only until a reboot without the card).
     */
    private fun isAway(ctx: Context, pkg: String): Boolean = try {
        val away = ApplicationInfo.FLAG_INSTALLED or ApplicationInfo.FLAG_EXTERNAL_STORAGE
        ctx.packageManager.getApplicationInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES).flags and away == away
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    /** A system app that was uninstalled for the user, with adb for example, is still in the firmware, and Android still knows it. */
    private fun isSystem(ctx: Context, pkg: String): Boolean = try {
        ctx.packageManager.getApplicationInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES).flags and ApplicationInfo.FLAG_SYSTEM != 0
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    /** Schedule the daily look, without network, unless it is already: called on boot, after an update of AppShelf and when it opens. */
    fun ensure(ctx: Context) {
        val js = ctx.getSystemService(JobScheduler::class.java)
        if (js.getPendingJob(JOB_ID) == null) js.schedule(
            JobInfo.Builder(JOB_ID, ComponentName(ctx, SyncJob::class.java))
                .setPeriodic(EVERY)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE)
                .setPersisted(true)
                .build(),
        )
    }
}

/**
 * Android tells here that an app was uninstalled, also while AppShelf is closed. This is also an occasion to look for installs and
 * updates, about which it tells a closed app nothing.
 */
class RemovalReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_PACKAGE_FULLY_REMOVED) return
        val pkg = intent.data?.schemeSpecificPart ?: return
        val time = System.currentTimeMillis()
        val app = ctx.applicationContext
        val pending = goAsync()
        Thread {
            try {
                HistoryStore.removed(app, pkg, time)
                HistoryStore.look(app)
            } finally {
                pending.finish()
            }
        }.start()
    }
}
