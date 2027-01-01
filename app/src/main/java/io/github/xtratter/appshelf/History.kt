package io.github.xtratter.appshelf

import org.json.JSONObject

/**
 * The history of installs, updates and uninstalls: what counts as an event, and when it happened. No Android dependencies, covered by
 * unit tests; [HistoryStore] keeps the entries and says when to look.
 *
 * Of all this, Android tells a closed app only about uninstalls. Installs and updates are found by comparing the phone with the last look, and
 * their time comes from Android, so it is right even if AppShelf looks later.
 */
object History {
    /** What happened to an app. The names are stored in the database, so they never change. */
    enum class Kind { INSTALLED, UPDATED, UNINSTALLED }

    /**
     * One entry. [version] and [code] are what the app had after it, for an uninstall the last known ones; empty and 0 — not known.
     * [oldVersion] and [oldCode] are only for an update. [noticed] — when it happened is not known, [time] is when AppShelf noticed it.
     * [id] is the place in the database, 0 — not stored yet.
     */
    data class Event(
        val kind: Kind, val pkg: String, val label: String, val time: Long, val noticed: Boolean = false,
        val version: String = "", val code: Long = 0, val oldVersion: String = "", val oldCode: Long = 0,
        val installer: String = "", val initiator: String = "", val id: Long = 0,
    ) {
        val source: Source get() = Source.of(installer, initiator, false)
    }

    /** Two dates of the same event differ by less than this. */
    private const val MOMENT = 60_000L

    /** A look and the broadcast about the same uninstall come within this time, whichever is first; a list of apps is never older when it is looked at. */
    private const val LATE = 10 * 60_000L

    private fun event(kind: Kind, a: AppInfo, time: Long, noticed: Boolean = false) =
        Event(kind, a.pkg, a.label, time, noticed, a.versionName, a.versionCode, installer = a.installer, initiator = a.initiator)

    private fun hasVersion(a: AppInfo) = a.versionCode != 0L || a.versionName.isNotEmpty()

    /** An app that was not there before: it was missing at [gone], 0 — not known. */
    private fun installed(a: AppInfo, gone: Long, now: Long): List<Event> = when {
        // back with its old date: its data was kept, or it was archived
        a.firstInstall <= 0 || a.firstInstall < gone ->
            listOf(if (a.lastUpdate > gone) event(Kind.INSTALLED, a, a.lastUpdate) else event(Kind.INSTALLED, a, now, noticed = true))
        // Android does not say which version it was at first
        a.updated -> listOf(event(Kind.INSTALLED, a, a.firstInstall).copy(version = "", code = 0), event(Kind.UPDATED, a, a.lastUpdate))
        else -> listOf(event(Kind.INSTALLED, a, a.firstInstall))
    }

    /**
     * [k] was uninstalled, and the only sign of it is that the app was installed again at [again]: it was before that, but nobody knows when.
     * It must not have the same time, or the order of the two would be lost.
     */
    private fun before(k: AppInfo, again: Long, noticed: Long = again) = event(Kind.UNINSTALLED, k, minOf(noticed, again - 1), noticed = true)

    /** What happened to an app that is still there, or there again; [k] is how it was before. */
    private fun changed(k: AppInfo, a: AppInfo, now: Long): List<Event> = when {
        // uninstalled and installed again meanwhile
        a.firstInstall > k.firstInstall -> listOf(before(k, a.firstInstall)) + installed(a, 0, now)
        // from history.json, which has no versions. For an app that had come back with its old install date it has a later one, and the last
        // update that Android tells may be only that return
        !hasVersion(k) -> if (a.updated && a.firstInstall >= k.firstInstall && a.lastUpdate > k.lastUpdate) listOf(event(Kind.UPDATED, a, a.lastUpdate)) else emptyList()
        a.versionCode == k.versionCode && a.versionName == k.versionName -> emptyList()
        else -> {
            val dated = a.lastUpdate > k.lastUpdate
            listOf(event(Kind.UPDATED, a, if (dated) a.lastUpdate else now, noticed = !dated).copy(oldVersion = k.versionName, oldCode = k.versionCode))
        }
    }

    /**
     * What has changed on the phone since the last look. [known] are the apps as they were then, [apps] all apps as they are [now],
     * [gone] is when apps were uninstalled the last time, as far as the entries tell, and [looked] is when the last look was, 0 — never: an
     * app with an older install date that was not there then has come back. System apps are left out.
     */
    fun look(known: Map<String, AppInfo>, apps: List<AppInfo>, gone: Map<String, Long>, now: Long, looked: Long = 0): List<Event> {
        val out = ArrayList<Event>()
        for (a in apps) if (!a.system) {
            val k = known[a.pkg]
            out += if (k == null) installed(a, maxOf(gone[a.pkg] ?: 0, looked - LATE), now) else changed(k, a, now)
        }
        val have = apps.mapTo(HashSet()) { it.pkg }
        for ((pkg, k) in known) if (pkg !in have) out += event(Kind.UNINSTALLED, k, after(now, k.firstInstall, k.lastUpdate), noticed = true)
        return out.sortedBy { it.time }
    }

    /**
     * When an uninstall is told [now] and the app has entries of these [times]: after them, even if the clock was ahead then. Otherwise the newest
     * entry would say that the app is still there.
     */
    private fun after(now: Long, vararg times: Long): Long = maxOf(now, times.max() + 1)

    /** What a look has to write: the [events], the apps to keep as they are now ([changed]) and those to forget ([missing]). [waiting] is how many wait for the next look. */
    data class Found(val events: List<Event>, val changed: List<AppInfo>, val missing: List<String>, val waiting: Int)

    /**
     * [look], and what of it can be written. The list [apps] may be older than what a broadcast or another look has written meanwhile, so
     * every app that differs is compared with what Android says at this moment: [updated] is the date of its last update, null — it is not
     * on the phone. If that is not what the list has, the app waits for the next look.
     */
    fun find(known: Map<String, AppInfo>, apps: List<AppInfo>, gone: Map<String, Long>, now: Long, looked: Long, updated: (String) -> Long?): Found {
        val events = look(known, apps, gone, now, looked)
        val byPkg = apps.associateBy { it.pkg }
        val changed = apps.filter { a -> !a.system && known[a.pkg]?.let { alike(it, a) } != true }
        val missing = known.keys.filter { it !in byPkg }
        val outdated = (changed.map { it.pkg } + missing).filterTo(HashSet()) { byPkg[it]?.lastUpdate != updated(it) }
        return Found(events.filter { it.pkg !in outdated }, changed.filter { it.pkg !in outdated }, missing.filter { it !in outdated }, outdated.size)
    }

    /** Is there nothing in [a] that a look has to remember? */
    private fun alike(k: AppInfo, a: AppInfo) = k.label == a.label && k.versionName == a.versionName && k.versionCode == a.versionCode &&
        k.installer == a.installer && k.initiator == a.initiator && k.firstInstall == a.firstInstall && k.lastUpdate == a.lastUpdate

    /**
     * What to write when Android says at [now] that the app [pkg] was uninstalled; null — nothing. [known] is the app as the last look
     * saw it, [last] the newest entry about it: if a look has noticed the same uninstall, a moment before or after, that entry, with its id, now
     * counts as exact. [back] is the install date of the app if it is on the phone again already, else 0.
     * [kept] — Android still had the app without its APK (see [kept]), and only now it is gone for good. It was not installed in between, so this is
     * no uninstall of its own: the entry from then gets the exact time. If the user has deleted it, there is nothing to write.
     */
    fun removed(pkg: String, known: AppInfo?, last: Event?, now: Long, back: Long = 0, kept: Boolean = false): Event? {
        val time = if (back > 0) minOf(now, back - 1) else now
        return when {
            known != null -> if (back > 0 && known.firstInstall >= back) null else {
                val late = if (back > 0) time else after(time, known.firstInstall, known.lastUpdate)
                event(Kind.UNINSTALLED, known, late, noticed = late > time)
            }
            kept -> last?.takeIf { it.kind == Kind.UNINSTALLED && it.noticed }?.let { it.copy(time = maxOf(it.time, time), noticed = false) }
            last != null && last.kind == Kind.UNINSTALLED && last.noticed && kotlin.math.abs(now - last.time) < LATE ->
                last.copy(time = minOf(last.time, time), noticed = false)
            // no look has seen it: installed and uninstalled in between. Its name is gone with it
            else -> {
                val late = if (back > 0) time else after(time, last?.time ?: 0)
                Event(Kind.UNINSTALLED, pkg, last?.label ?: pkg, late, noticed = late > time)
            }
        }
    }

    /**
     * The apps that Android still has without their APK, because they were archived or uninstalled without their data: a look takes that for an
     * uninstall, and Android says nothing. But when such an app is removed for good, it does, although the app was not there again. So a look notes them:
     * [before] are those of the last look, [missing] the apps that this one has not found any more, [gone] all uninstalled apps, also the forgotten ones, [onPhone] those that are
     * there, and [keeps] says whether Android has an app in this way now.
     */
    fun kept(before: Set<String>, missing: Collection<String>, gone: List<AppInfo>, onPhone: Set<String>, keeps: (String) -> Boolean): Set<String> =
        (before + missing + gone.filter { it.noticed || it.archived }.map { it.pkg }).filterTo(HashSet()) { it !in onPhone && keeps(it) }

    /**
     * Those of the [forgotten] apps that are installed again, so that their next uninstall counts like any other. The list [onPhone] may be older than what the user
     * has done meanwhile, so [isThere] asks Android once more.
     */
    fun back(forgotten: Collection<String>, onPhone: Set<String>, isThere: (String) -> Boolean): List<String> = forgotten.filter { it in onPhone && isThere(it) }

    // ---------- for the window ----------

    /** Does [e] fit the search [q] (in lower case): its name, package or one of its versions? */
    fun matches(e: Event, q: String): Boolean =
        q in e.label.lowercase() || q in e.pkg.lowercase() || q in e.version.lowercase() || q in e.oldVersion.lowercase()

    /**
     * «1.11 → 1.12», with [short] for each version; if both would look the same, «1.12 (11 → 12)» or, without different numbers, the whole
     * names. Empty — nothing is known.
     */
    fun versions(e: Event, short: (String) -> String = { it }): String {
        val old = short(e.oldVersion)
        val new = short(e.version)
        return when {
            e.oldVersion.isEmpty() && e.oldCode == 0L -> new
            old != new -> "$old → $new"
            e.oldCode != e.code && e.oldCode > 0 && e.code > 0 -> "$new (${e.oldCode} → ${e.code})".trim()
            e.oldVersion != e.version -> e.oldVersion + " → " + e.version
            else -> new
        }
    }

    /**
     * An uninstalled app as its card shows it, from all its [events], the newest first: the last known version and source, and the dates
     * of its last time on the phone, if they are known: a time that was only noticed is not the date. Without an update, the last one is the
     * install, as Android says it for installed apps. When it was uninstalled is only said
     * if that is the newest entry.
     */
    fun lastKnown(events: List<Event>): AppInfo {
        val stay = events.drop(if (events.first().kind == Kind.UNINSTALLED) 1 else 0).takeWhile { it.kind != Kind.UNINSTALLED }
        val version = events.firstOrNull { it.version.isNotEmpty() || it.code != 0L }
        val origins = events.filter { it.installer.isNotEmpty() || it.initiator.isNotEmpty() }
        val origin = origins.firstOrNull { it.installer != Source.SOME_STORE } ?: origins.firstOrNull()
        fun time(kind: Kind) = stay.firstOrNull { it.kind == kind }?.takeUnless { it.noticed }?.time ?: 0
        return AppInfo(events.first().label, events.first().pkg, version?.version.orEmpty(), version?.code ?: 0, origin?.installer.orEmpty(), origin?.initiator.orEmpty(),
            firstInstall = time(Kind.INSTALLED), lastUpdate = time(if (stay.any { it.kind == Kind.UPDATED }) Kind.UPDATED else Kind.INSTALLED),
            uninstalled = events.first().takeIf { it.kind == Kind.UNINSTALLED }?.time ?: 0, noticed = events.first().let { it.kind == Kind.UNINSTALLED && it.noticed })
    }

    /**
     * The uninstalled apps for the app list, the last one first: those whose newest entry is an uninstall, without the [forgotten] ones.
     * [events] are the entries, the newest first, at least all those of every app that was ever uninstalled. An app that the phone has again and no look has
     * seen yet is still among them.
     */
    fun gone(events: List<Event>, forgotten: Set<String>): List<AppInfo> =
        events.groupBy { it.pkg }.filter { (pkg, own) -> own.first().kind == Kind.UNINSTALLED && pkg !in forgotten }.map { lastKnown(it.value) }

    // ---------- history.json ----------

    /** What [parseOld] has read: the entries, and the apps that were on the phone when it was written. */
    data class Old(val events: List<Event>, val known: Map<String, AppInfo>)

    /**
     * history.json of the versions before the database: for every app its last install and its last uninstall. It has no versions, and
     * the store only by its [Source], so the first store of that kind stands for it, or [Source.SOME_STORE]. The uninstalls were found when AppShelf was opened.
     */
    fun parseOld(text: String): Old {
        val o = JSONObject(text)
        val events = ArrayList<Event>()
        val known = HashMap<String, AppInfo>()
        for (pkg in o.keys()) {
            val e = o.getJSONObject(pkg)
            val source = Source.entries.firstOrNull { it.name == e.optString("s") }
            val installer = when (source) {
                Source.APK -> Source.PACKAGE_INSTALLERS.first()
                Source.OTHER -> Source.SOME_STORE
                else -> source?.stores?.firstOrNull().orEmpty()
            }
            val a = AppInfo(e.optString("l").ifEmpty { pkg }, pkg, installer = installer, firstInstall = e.optLong("i"))
            if (a.firstInstall > 0) events += event(Kind.INSTALLED, a, a.firstInstall)
            val removed = e.optLong("r")
            if (removed > 0) events += event(Kind.UNINSTALLED, a, removed, noticed = true) else known[pkg] = a
        }
        return Old(events.sortedBy { it.time }, known)
    }

    // ---------- lists ----------

    private const val DAY = 24 * 60 * 60 * 1000L

    /**
     * What older lists of this phone tell, by the same rules as a look: the installs, updates and uninstalls between them, the oldest
     * first. Lists limited to tags are skipped. Apps may be left out of a list in other ways too, and the list does not say so: one that is in a
     * later list with the same install date was there all the time.
     */
    fun fromVersions(versions: List<Snapshot>): List<Event> {
        val out = ArrayList<Event>()
        val last = HashMap<String, AppInfo>()
        /** Apps that the newest lists do not have, and when the first of these lists was made. */
        val missing = HashMap<String, Long>()
        for (s in versions.filter { it.created > 0 && it.limited.isEmpty() }.sortedBy { it.created }) {
            for (a in s.apps) if (!a.system) {
                val k = last.put(a.pkg, a)
                val since = missing.remove(a.pkg)
                out += when {
                    k == null -> installed(a, 0, s.created)
                    since != null && a.firstInstall > k.firstInstall -> listOf(before(k, a.firstInstall, since)) + installed(a, 0, s.created)
                    else -> changed(k, a, s.created)
                }
            }
            val have = s.apps.mapTo(HashSet()) { it.pkg }
            for (pkg in last.keys) if (pkg !in have) missing.putIfAbsent(pkg, s.created)
        }
        for ((pkg, since) in missing) out += event(Kind.UNINSTALLED, last.getValue(pkg), since, noticed = true)
        return out.sortedBy { it.time }
    }

    /**
     * What [found] in older lists adds to [mine], the entries that are there already: new entries (without an id) and completed ones.
     * [installed] tells the install date of an app that is on the phone now, null — it is not there. An entry that is there already gets only
     * what it lacks, a version or the source: its time stays, because a list does not say why an app is missing. The end must fit the phone: an
     * app that is not there gets an uninstall, noticed at [now], and one that is there again its last install, if they are missing.
     */
    fun merge(mine: List<Event>, found: List<Event>, now: Long, installed: (String) -> Long?): List<Event> {
        val before = mine.associateBy { it.id }
        val byPkg = mine.groupBy { it.pkg }
        val out = ArrayList<Event>()
        for ((pkg, new) in found.groupBy { it.pkg }) {
            val log = byPkg[pkg].orEmpty().toMutableList()
            val date = installed(pkg)
            // the log may lack installs that only the lists know: they too separate one uninstall from the next
            val installs = new.filter { it.kind == Kind.INSTALLED }
            for (f in new.sortedBy { it.time }) {
                if (f.kind == Kind.UNINSTALLED && wasThere(f, log + new, date)) continue
                val i = log.indexOfFirst { same(it, f, log + installs) }
                if (i < 0) log += f else log[i] = completed(log[i], f)
            }
            val last = log.maxByOrNull { it.time }
            if (last != null && date == null && last.kind != Kind.UNINSTALLED)
                log += last.copy(kind = Kind.UNINSTALLED, time = maxOf(now, last.time + 1), noticed = true, oldVersion = "", oldCode = 0, id = 0)
            if (last != null && date != null && date > last.time && last.kind == Kind.UNINSTALLED) log += Event(Kind.INSTALLED, pkg, last.label, date)
            out += log.filter { it.id == 0L || it != before[it.id] }
        }
        return out
    }

    /**
     * Was the app still on the phone after [f], its uninstall according to the lists? Then it was only left out of them: it is there since before
     * ([date], when it was installed), or the next of the entries [all] is an update.
     */
    private fun wasThere(f: Event, all: List<Event>, date: Long?): Boolean =
        date != null && date in 1 until f.time || all.filter { it.time > f.time }.minByOrNull { it.time }?.kind == Kind.UPDATED

    /** Do [m] and [f], from a list, mean the same event? [all] are the entries among which an install may separate them. */
    private fun same(m: Event, f: Event, all: List<Event>): Boolean {
        if (m.kind != f.kind) return false
        val apart = kotlin.math.abs(m.time - f.time)
        return when (f.kind) {
            Kind.INSTALLED -> apart < MOMENT
            Kind.UPDATED -> apart < MOMENT || m.code == f.code && m.version == f.version && (apart < DAY || f.noticed)
            // an app must be installed again before it can be uninstalled again
            Kind.UNINSTALLED -> all.none { it.kind == Kind.INSTALLED && it.time >= minOf(m.time, f.time) && it.time < maxOf(m.time, f.time) }
        }
    }

    private fun completed(m: Event, f: Event): Event {
        var e = m
        if (e.version.isEmpty() && e.code == 0L) e = e.copy(version = f.version, code = f.code)
        if (e.oldVersion.isEmpty() && e.oldCode == 0L) e = e.copy(oldVersion = f.oldVersion, oldCode = f.oldCode)
        if ((e.installer.isEmpty() && e.initiator.isEmpty() || e.installer == Source.SOME_STORE) && (f.installer.isNotEmpty() || f.initiator.isNotEmpty()))
            e = e.copy(installer = f.installer, initiator = f.initiator)
        return e
    }

    /** Сравнение двух списков: что есть только в [a] и что только в [b] (по названию). */
    fun compare(a: List<AppInfo>, b: List<AppInfo>): Pair<List<AppInfo>, List<AppInfo>> {
        val ap = a.mapTo(HashSet()) { it.pkg }
        val bp = b.mapTo(HashSet()) { it.pkg }
        return ListFile.sorted(a.filter { it.pkg !in bp }) to ListFile.sorted(b.filter { it.pkg !in ap })
    }

    /**
     * Приложения, которые есть в обоих списках, но в разных версиях: пары (из [a], из [b]). Сравнивается versionCode,
     * а если его в одном из списков нет (CSV) — versionName.
     */
    fun differ(a: List<AppInfo>, b: List<AppInfo>): List<Pair<AppInfo, AppInfo>> {
        val bp = b.associateBy { it.pkg }
        val out = a.mapNotNull { x ->
            val y = bp[x.pkg] ?: return@mapNotNull null
            val differ = if (x.versionCode > 0 && y.versionCode > 0) x.versionCode != y.versionCode
                else x.versionName.isNotBlank() && y.versionName.isNotBlank() && x.versionName != y.versionName
            if (differ) x to y else null
        }
        val byPkg = out.associateBy { it.first.pkg }
        return ListFile.sorted(out.map { it.first }).map { byPkg.getValue(it.pkg) }
    }
}
