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
import android.database.sqlite.SQLiteOpenHelper
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File

/**
 * Where the history is kept: the database history.db, only on this phone. The table «events» has the entries, «apps» every app as
 * the last look saw it. A look compares the phone with «apps» and not with the entries, so deleted entries do not come back.
 * «forgotten» has the uninstalled apps that the user does not want in the app list; an app leaves it when it is installed again.
 * «kept» has the uninstalled apps that Android still has without their APK, see [History.kept].
 * What counts as an event is decided in [History].
 *
 * After EventLog.kt of Zero Apps (https://github.com/AbsoluteXYZero/ZeroApps), whose log comes from Installalogs
 * (https://github.com/seoulcodingcafe/Installalogs); both GPL-3.0-or-later.
 *
 * Reading and writing the entries uses the disk: not for the main thread. [has], [gone], [isForgotten], [watch], [unwatch], [mark] and [ensure] do not.
 */
object HistoryStore {
    /** The daily look; the other numbers are in [Sync] and [LocalBackup]. */
    const val JOB_ID = 6
    private const val EVERY = 24 * 60 * 60 * 1000L

    /** When the last look was. */
    private const val LOOKED = "CREATE TABLE looked (id INTEGER PRIMARY KEY, time INTEGER NOT NULL)"

    private const val FORGOTTEN = "CREATE TABLE forgotten (pkg TEXT PRIMARY KEY NOT NULL)"

    private const val KEPT = "CREATE TABLE kept (pkg TEXT PRIMARY KEY NOT NULL)"

    private var helper: Helper? = null
    private val main = Handler(Looper.getMainLooper())

    private fun oldFile(ctx: Context) = File(ctx.filesDir, "history.json")

    private class Helper(private val ctx: Context) : SQLiteOpenHelper(ctx, "history.db", null, 4) {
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
            db.execSQL(FORGOTTEN)
            db.execSQL(KEPT)
            val file = oldFile(ctx)
            if (!file.exists()) return
            val text = file.readText()
            val old = try { History.parseOld(text) } catch (e: org.json.JSONException) { damaged = true; return }
            for (e in old.events) insert(db, e)
            for (a in old.known.values) put(db, a)
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) db.execSQL(LOOKED)
            if (oldVersion < 3) db.execSQL(FORGOTTEN)
            if (oldVersion < 4) db.execSQL(KEPT)
        }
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

    /** The uninstalled apps for the app list ([History.gone]); the same object until something changes. Null — not read yet. */
    @Volatile var gone: List<AppInfo>? = null
        private set

    @Volatile private var forgotten: Set<String> = emptySet()

    /** Has the user taken the uninstalled app [pkg] off the app list? */
    fun isForgotten(pkg: String): Boolean = pkg in forgotten

    /** Keep in memory what the screen asks for. [pkgs] comes last: it says that all of it is there. */
    private fun remember(ctx: Context, db: SQLiteDatabase) {
        val all = db.rawQuery("SELECT DISTINCT pkg FROM events", null).all { it.getString(0) }.toHashSet()
        val without = names(db, "forgotten")
        // only of apps that were ever uninstalled: the updates of the others can be very many
        gone = History.gone(db.rawQuery(EVENT + "WHERE pkg IN (SELECT pkg FROM events WHERE kind = ?) ORDER BY time DESC, id DESC",
            arrayOf(History.Kind.UNINSTALLED.name)).all(::event), without).map { withArchive(ctx, it) }
        forgotten = without
        pkgs = all
    }

    /** [remember] after something was written. That is done then, so a failure here only means to read again the next time. */
    private fun refresh(ctx: Context, db: SQLiteDatabase, always: Boolean = true) {
        val old = gone
        try { remember(ctx, db) } catch (e: Exception) { Log.w("AppShelf", "history: not read again", e); pkgs = null }
        if (always || gone != old) changed() else gone = old
    }

    /** The packages in [table], «forgotten» or «kept». */
    private fun names(db: SQLiteDatabase, table: String): Set<String> = db.rawQuery("SELECT pkg FROM $table", null).all { it.getString(0) }.toHashSet()

    private fun row(pkg: String) = ContentValues().apply { put("pkg", pkg) }

    /** Read what [has] and [gone] tell, unless it is known already: before the first look, which takes longer. */
    @Synchronized
    fun prepare(ctx: Context) {
        if (pkgs == null) try { remember(ctx, db(ctx)) } catch (e: Exception) { Log.w("AppShelf", "history: not read", e) }
    }

    /** How many entries each app has. */
    @Synchronized
    fun counts(ctx: Context): Map<String, Int> =
        db(ctx).rawQuery("SELECT pkg, COUNT(*) FROM events GROUP BY pkg", null).all { it.getString(0) to it.getInt(1) }.toMap()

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
        val uninstalls = db.rawQuery("SELECT pkg, MAX(time) FROM events WHERE kind = ? GROUP BY pkg", arrayOf(History.Kind.UNINSTALLED.name))
            .all { it.getString(0) to it.getLong(1) }.toMap()
        val looked = db.rawQuery("SELECT time FROM looked", null).all { it.getLong(0) }.firstOrNull() ?: 0
        val now = System.currentTimeMillis()
        val found = History.find(known, all, uninstalls, now, looked) { info(ctx, it)?.lastUpdateTime }
        val without = names(db, "forgotten")
        val back = History.back(without, byPkg) { info(ctx, it) != null }
        prepare(ctx)
        val before = names(db, "kept")
        // one of them may have been installed and archived since the last look: nothing else tells that
        val uninstalled = (gone.orEmpty() + without.map { AppInfo(it, it, uninstalled = 1) }).map { withArchive(ctx, it) }
        val kept = History.kept(before, found.missing, uninstalled, byPkg) { isKept(ctx, it) }
        db.beginTransaction()
        try {
            for (e in found.events) insert(db, e)
            for (a in found.changed) put(db, a)
            for (pkg in found.missing) db.delete("apps", "pkg = ?", arrayOf(pkg))
            for (pkg in back) db.delete("forgotten", "pkg = ?", arrayOf(pkg))
            for (pkg in before - kept) db.delete("kept", "pkg = ?", arrayOf(pkg))
            for (pkg in kept - before) db.replaceOrThrow("kept", null, row(pkg))
            db.replaceOrThrow("looked", null, ContentValues().apply { put("id", 1); put("time", now) })
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        // without news an app may still have been archived since, or got back and archived again
        refresh(ctx, db, always = found.events.isNotEmpty() || back.isNotEmpty())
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
        val kept = pkg in names(db, "kept")
        val e = History.removed(pkg, known, last, time, back = info(ctx, pkg)?.firstInstallTime ?: 0, kept = kept)
        if (e == null && !kept) return
        db.beginTransaction()
        try {
            db.delete("kept", "pkg = ?", arrayOf(pkg))
            if (e != null && e.id > 0) db.update("events", values(e), "id = ?", arrayOf(e.id.toString()))
            if (e != null && e.id == 0L) {
                insert(db, e)
                db.delete("forgotten", "pkg = ?", arrayOf(pkg))   // it was there again, even if no look has seen it
            }
            if (e != null) db.delete("apps", "pkg = ?", arrayOf(pkg))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        refresh(ctx, db)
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
        refresh(ctx, db)
        return events.size
    }

    /** Delete the entries of the app [pkg], or of all apps. False — they could not be deleted. */
    @Synchronized
    fun delete(ctx: Context, pkg: String? = null): Boolean = try {
        if (pkg == null) db(ctx).delete("events", null, null) else db(ctx).delete("events", "pkg = ?", arrayOf(pkg))
        deleted += pkg
        refresh(ctx, db(ctx))
        true
    } catch (e: Exception) {
        Log.w("AppShelf", "history: not deleted", e)
        false
    }

    /**
     * Take the uninstalled apps [pkgs] off the app list until they have been installed again; with [entries] their history is deleted too.
     * False — it could not be written, and nothing has changed.
     */
    @Synchronized
    fun forget(ctx: Context, pkgs: Collection<String>, entries: Boolean): Boolean = writeForgotten(ctx, pkgs) { db, pkg ->
        db.replaceOrThrow("forgotten", null, row(pkg))
        if (entries) db.delete("events", "pkg = ?", arrayOf(pkg))
    }.also { if (it && entries) deleted += pkgs }

    /** Undo [forget] for the app [pkg]; deleted entries do not come back. */
    @Synchronized
    fun recall(ctx: Context, pkg: String): Boolean = writeForgotten(ctx, listOf(pkg)) { db, p -> db.delete("forgotten", "pkg = ?", arrayOf(p)) }

    private fun writeForgotten(ctx: Context, pkgs: Collection<String>, write: (SQLiteDatabase, String) -> Unit): Boolean = try {
        val db = db(ctx)
        db.beginTransaction()
        try {
            for (pkg in pkgs) write(db, pkg)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        refresh(ctx, db)
        true
    } catch (e: Exception) {   // a damaged database is closed in between, and then ending the transaction fails in another way
        Log.w("AppShelf", "history: not forgotten", e)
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

    /** Is the app [pkg] not installed, but Android still has it: archived, or uninstalled without its data? */
    private fun isKept(ctx: Context, pkg: String): Boolean = info(ctx, pkg) == null && try {
        ctx.packageManager.getApplicationInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    /**
     * The uninstalled app [a] as it is if Android has only archived it (Android 15 and later): without its APK, but with its data and icon. The history takes that for
     * an uninstall, and it was not told when it happened, but Android knows.
     */
    fun withArchive(ctx: Context, a: AppInfo): AppInfo {
        if (Build.VERSION.SDK_INT < 35 || a.uninstalled == 0L) return a
        return try {
            val p = ctx.packageManager.getPackageInfo(a.pkg, PackageManager.PackageInfoFlags.of(PackageManager.MATCH_ARCHIVED_PACKAGES))
            if (p.applicationInfo?.isArchived != true) return a
            val time = p.archiveTimeMillis
            if (time > 0) a.copy(archived = true, uninstalled = time, noticed = false) else a.copy(archived = true)
        } catch (e: PackageManager.NameNotFoundException) {
            a
        }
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
