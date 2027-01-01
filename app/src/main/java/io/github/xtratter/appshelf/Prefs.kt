package io.github.xtratter.appshelf

import io.github.xtratter.uikit.Haptics
import android.content.Context
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** What kind of value a preference has. Android throws an exception when it is read as another kind than it was written. */
internal enum class PrefKind {
    BOOL, INT, LONG, TEXT, SET;

    fun fits(v: Any): Boolean = when (this) {
        BOOL -> v is Boolean
        INT -> v is Int
        LONG -> v is Long
        TEXT -> v is String
        SET -> v is Set<*>
    }
}

/** Сохранённые настройки. */
class Prefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("prefs", Context.MODE_PRIVATE)
    /**
     * Вид (тема, прозрачность) — отдельно и без резервной копии Android: иначе после переустановки система
     * возвращала прежнюю тему вместо темы по умолчанию («Как в системе»).
     */
    private val ui = ctx.applicationContext.getSharedPreferences("ui", Context.MODE_PRIVATE)

    /**
     * The kind of each preference, for [importMap]. Those made with [bool], [int], [long] and [str] add themselves; the others are here,
     * and a new one of these must be added. It has to stay above all of them.
     */
    private val kinds = hashMapOf(
        "theme" to PrefKind.TEXT, "row_style" to PrefKind.TEXT, "app_order" to PrefKind.TEXT, "app_order_reversed" to PrefKind.BOOL,
        "gone_order" to PrefKind.TEXT, "gone_order_reversed" to PrefKind.BOOL,
        "translucent" to PrefKind.BOOL, "excluded" to PrefKind.SET, "save_skipped" to PrefKind.SET, "save_by_tags" to PrefKind.BOOL,
        "save_tags" to PrefKind.SET, "local_on_launch" to PrefKind.BOOL, "dav_pass" to PrefKind.TEXT, "upd_notified" to PrefKind.SET, "local_names" to PrefKind.SET)

    /** Настройки для переноса (без служебных отметок и ссылок на файлы этого телефона); пароль — отдельно. */
    fun exportMap(): Map<String, Any> {
        val out = LinkedHashMap<String, Any>()
        for ((k, v) in sp.all) if (k !in NOT_EXPORTED && v != null) out[k] = v
        for ((k, v) in ui.all) if (v != null) out["ui." + k] = v
        return out
    }

    /**
     * Apply settings from a file, with the types that they have there. One of another type than here (the file was edited or damaged) is
     * left out: reading it would end the app, at every start again.
     */
    fun importMap(m: Map<String, Any>) {
        val e = sp.edit(); val u = ui.edit()
        for ((key, v) in m) {
            val (ed, k) = if (key.startsWith("ui.")) u to key.removePrefix("ui.") else e to key
            if (k in NOT_EXPORTED || kinds[k]?.fits(v) == false) continue
            when (v) {
                is Boolean -> ed.putBoolean(k, v)
                is Int -> ed.putInt(k, v)
                is Long -> ed.putLong(k, v)
                is String -> ed.putString(k, v)
                is Set<*> -> ed.putStringSet(k, v.map { it.toString() }.toSet())
            }
        }
        e.apply(); u.apply()
    }

    companion object {
        /**
         * Not exported: WebDAV password (handled separately), runtime state, and what belongs to this phone's storage:
         * file/folder URIs, plus which of them local backup uses, whether it saves on launch and shares through the folder. Nor its folder on the
         * server: with the same one, two phones would delete each other's lists.
         */
        val NOT_EXPORTED = setOf("dav_pass", "dav_device", "autosave_uri", "apk_folder_uri", "local_folder_uri", "local_target", "local_on_launch", "local_share", "last_saved", "last_saved_name",
            "sync_next", "sync_last", "sync_ok", "sync_msg", "sync_pending", "links_dirty", "links_synced",
            "local_next", "local_last", "local_ok", "local_msg", "local_pending", "local_last_hash",
            "local_last_doc", "local_launch_at", "local_launch_doc", "local_installed", "local_before", "local_links_bad", "dav_links_bad", "local_share_since", "local_share_msg", "local_share_dirty", "local_share_synced",
            "local_name", "local_names", "local_last_file", "local_last_created", "local_last_sum", "local_last_size", "local_clash", "local_failing", "dav_known", "dav_before",
            "upd_notified", "catalog_fetched", "catalog_fetched_url", "catalog_etag", "fdroid_etag", "apk_last", "apk_last_count", "apk_last_place", "settings_saved")
    }

    var theme: String
        get() = ui.getString("theme", null) ?: Theme.DEFAULT.name
        set(v) = ui.edit().putString("theme", v).apply()
    fun theme(): Theme = runCatching { Theme.valueOf(theme) }.getOrDefault(Theme.DEFAULT)


    /** How much a list row shows; a part of the look, like the theme. */
    var rowStyle: RowStyle
        get() = runCatching { RowStyle.valueOf(ui.getString("row_style", null)!!) }.getOrDefault(RowStyle.NORMAL)
        set(v) = ui.edit().putString("row_style", v.name).apply()

    /** Order of the app list, also only a part of the look: saved lists are always sorted by name. */
    var appOrder: AppOrder
        get() = runCatching { AppOrder.valueOf(ui.getString("app_order", null)!!) }.getOrDefault(AppOrder.NAME)
        set(v) = ui.edit().putString("app_order", v.name).apply()
    /** Is the order reversed? The same for every order. */
    var appOrderReversed: Boolean
        get() = ui.getBoolean("app_order_reversed", false)
        set(v) = ui.edit().putBoolean("app_order_reversed", v).apply()
    /** The same for the uninstalled apps: their list has an order of its own. */
    var goneOrder: AppOrder
        get() = runCatching { AppOrder.valueOf(ui.getString("gone_order", null)!!) }.getOrDefault(AppOrder.UNINSTALLED)
        set(v) = ui.edit().putString("gone_order", v.name).apply()
    var goneOrderReversed: Boolean
        get() = ui.getBoolean("gone_order_reversed", false)
        set(v) = ui.edit().putBoolean("gone_order_reversed", v).apply()

    /** Показывать системные приложения (предустановленные, без обновлений из магазина — тоже). */
    var showSystem by bool("show_system", false)

    /** Are uninstalled apps in the app list: a filter of their own, and in the search? The history records them either way. */
    var showUninstalled by bool("show_uninstalled", true)
    private var forget by str("forget_scope", ForgetScope.LIST.name)
    /** What «Forget» deletes of an uninstalled app. */
    var forgetScope: ForgetScope
        get() = runCatching { ForgetScope.valueOf(forget) }.getOrDefault(ForgetScope.LIST)
        set(v) { forget = v.name }

    /** Резервные копии APK: куда ([ApkBackup.Dest]), папка на телефоне, что копировать, обновлять ли при отправке. */
    var apkDest by str("apk_dest", "")
    var apkFolderUri by str("apk_folder_uri", "")
    var apkScope by str("apk_scope", ApkBackup.Scope.APK_ONLY.name)
    var apkAuto by bool("apk_auto", false)

    /** Прозрачность интерфейса (тональные поверхности слегка прозрачны). */
    var translucent: Boolean
        get() = ui.getBoolean("translucent", true)
        set(v) = ui.edit().putBoolean("translucent", v).apply()

    /** Сила отклика вибрацией ([Haptics.Level]). */
    var haptics by str("haptics", Haptics.Level.MEDIUM.name)
    fun haptics(): Haptics.Level = runCatching { Haptics.Level.valueOf(haptics) }.getOrDefault(Haptics.Level.MEDIUM)
    var hapticsEngine by str("haptics_engine", Haptics.Engine.AUTO.name)



    /** Packages marked as left out: never in the saved list (file, Share, backups), whichever way it is chosen, see [SaveChoice]. */
    var excluded: Set<String>
        get() = sp.getStringSet("excluded", null)?.toSet() ?: emptySet()   // копия: set из prefs менять нельзя
        set(v) = sp.edit().putStringSet("excluded", HashSet(v)).apply()

    /** Packages unticked in «Apps in the list»; stored this way, a newly installed app is ticked. Set by [chooseApps]. */
    val saveSkipped: Set<String> get() = sp.getStringSet("save_skipped", null)?.toSet() ?: emptySet()
    /** Is the saved list made by [saveTags] and not by [saveSkipped]? */
    val saveByTags: Boolean get() = sp.getBoolean("save_by_tags", false)
    /** Make the saved list of single apps: all but [skipped]. The ticked tags are kept for the next time. */
    fun chooseApps(skipped: Set<String>) = sp.edit().putStringSet("save_skipped", HashSet(skipped)).putBoolean("save_by_tags", false).apply()
    /** Make the saved list of the apps with one of the [tags]; none — of the ticked apps again. */
    fun chooseTags(tags: Set<String>) = sp.edit().putStringSet("save_tags", HashSet(tags)).putBoolean("save_by_tags", tags.isNotEmpty()).apply()

    /** Tags ticked in «Apps with tags», also while the list is not made by them ([saveByTags]). */
    var saveTags: Set<String>
        get() = sp.getStringSet("save_tags", null)?.toSet() ?: emptySet()
        set(v) = sp.edit().putStringSet("save_tags", HashSet(v)).apply()
    /** Set [saveTags] and wait until it is on disk. */
    @android.annotation.SuppressLint("ApplySharedPref")
    fun commitSaveTags(v: Set<String>) { sp.edit().putStringSet("save_tags", HashSet(v)).commit() }

    /** Single-file SAF URI (content://…) for local backup; also used by legacy autosave setups. */
    var autosaveUri by str("autosave_uri", "")

    // ---------- Local backup ----------

    /** Local backup destination mode ([LocalBackup.Target]); empty falls back to FILE when [autosaveUri] is set. */
    var localTarget by str("local_target", "")
    /** Persisted SAF folder tree URI for versioned local backups. */
    var localFolderUri by str("local_folder_uri", "")
    /** How many versions to keep in folder mode; 1 overwrites AppShelf.json in-place. */
    var localKeep by int("local_keep", 10)
    /** Whether to also save when AppShelf opens or exclusions change (defaults to true for legacy autosaveUri). */
    var localOnLaunch: Boolean
        get() = LocalBackup.resolveOnLaunch(sp.contains("local_on_launch"), sp.getBoolean("local_on_launch", false), autosaveUri)
        set(v) = sp.edit().putBoolean("local_on_launch", v).apply()

    /** Are links, notes, ratings and favourites shared with other phones through the folder? Never with a single file. */
    var localShare by bool("local_share", false)

    var localRepeat by str("local_repeat", Repeat.OFF.name)
    /** Default weekdays (Calendar: 1 = Sunday … 7 = Saturday). */
    var localDays by int("local_days", (2..6).sumOf { Schedule.bit(it) })
    var localEvery by int("local_every", 3)
    var localHour by int("local_hour", 21)
    var localMinute by int("local_minute", 0)
    var localAnchor by long("local_anchor", 0L)

    fun localSchedule() = Schedule(
        runCatching { Repeat.valueOf(localRepeat) }.getOrDefault(Repeat.OFF),
        localHour, localMinute, localDays, localEvery, localAnchor,
    )

    fun setLocalSchedule(s: Schedule) {
        sp.edit()
            .putString("local_repeat", s.repeat.name)
            .putInt("local_days", s.days)
            .putInt("local_every", s.every)
            .putInt("local_hour", s.hour)
            .putInt("local_minute", s.minute)
            .putLong("local_anchor", s.anchor)
            .apply()
    }

    /** Scheduled local backup runtime state (not exported). */
    var localNext by long("local_next", 0L)
    var localLast by long("local_last", 0L)
    var localOk by bool("local_ok", false)
    var localMsg by str("local_msg", "")
    var localPending by bool("local_pending", false)
    var localLastHash by str("local_last_hash", "")
    /** Document ID of the version that [localLastHash] describes (folder mode). */
    var localLastDoc by str("local_last_doc", "")
    /** Last on-launch save, and the version that the next one in the same burst replaces ([LocalBackup.inLaunchBurst]). */
    var localLaunchAt by long("local_launch_at", 0L)
    var localLaunchDoc by str("local_launch_doc", "")
    /** What the user calls this phone in the folder; empty — as in Android's settings. */
    var localName by str("local_name", "")
    /** All names that this phone has saved to the folder under, and when the last time was: its older lists stay its own ([LocalBackup.owner]). */
    var localNames: Map<String, Long>
        get() = sp.getStringSet("local_names", null).orEmpty().associate { it.substringAfter(' ') to (it.substringBefore(' ').toLongOrNull() ?: 0L) }
        set(v) = sp.edit().putStringSet("local_names", v.mapTo(HashSet()) { (name, at) -> "$at $name" }).apply()
    /** Of the last list written to the folder: the newest name, when the list was made, its SHA-256 and its size. */
    var localLastFile by str("local_last_file", "")
    var localLastCreated by long("local_last_created", 0L)
    var localLastSum by str("local_last_sum", "")
    var localLastSize by long("local_last_size", 0L)
    /** When another phone was seen saving under the same name ([LocalBackup.clash]); 0 — never. */
    var localClash by long("local_clash", 0L)
    /** Since when saving fails in a way that may pass ([LocalBackup.givesUp]); 0 — it does not. */
    var localFailing by long("local_failing", 0L)
    /** The installation of AppShelf that has saved to the folder (when it was installed); 0 — none yet. Android's backup may bring the settings of an earlier one. */
    var localInstalled by long("local_installed", 0L)
    /** The name of a list in the folder from before this installation, with apps that the phone did not have at the first save. It is never deleted. */
    var localBefore by str("local_before", "")
    /** The links.json in the folder is not one of AppShelf, or damaged: it is left alone, and nothing is shared. The same for the server. */
    var localLinksBad by bool("local_links_bad", false)
    var davLinksBad by bool("dav_links_bad", false)
    /** Since when sharing through the folder fails (0 — it does not), and why: see [LocalBackup.tellsSharing]. */
    var localShareSince by long("local_share_since", 0L)
    var localShareMsg by str("local_share_msg", "")
    /** As [linksDirty] and [linksSynced], for the folder: it matters only if that belongs to another app, maybe a cloud. */
    var localShareDirty by bool("local_share_dirty", false)
    var localShareSynced by long("local_share_synced", 0L)
    /** Когда список последний раз сохранялся (любым способом) и куда. */
    var lastSaved by long("last_saved", 0L)
    var lastSavedName by str("last_saved_name", "")
    /** Последние копии APK: когда и сколько приложений сохранено (вместе с уже сохранёнными ранее). */
    var apkLast by long("apk_last", 0L)
    var apkLastCount by int("apk_last_count", 0)
    /** Where they were made ([ApkBackup.place]); empty — not noted, by an older version. */
    var apkLastPlace by str("apk_last_place", "")
    /** Когда последний раз сохраняли настройки приложения (в файл или на сервер). */
    var settingsSaved by long("settings_saved", 0L)

    // ---------- WebDAV ----------

    /** Папка на сервере, например https://cloud.example.com/remote.php/dav/files/имя/AppShelf. */
    var davUrl by str("dav_url", "")
    var davUser by str("dav_user", "")
    /** Пароль хранится зашифрованным ключом Android Keystore ([Secret]). */
    var davPass: String
        get() = Secret.decrypt(sp.getString("dav_pass", null).orEmpty())
        set(v) = sp.edit().putString("dav_pass", if (v.isEmpty()) "" else Secret.encrypt(v)).apply()
    /** Папка этого телефона на сервере; пустая — имя телефона («POCO F3»). */
    var davDevice by str("dav_device", "")
    /** The installation, server and folder that the list was last sent from and to; another one may find a list there from before a reset. */
    var davKnown by str("dav_known", "")
    /** As [localBefore], on the server. */
    var davBefore by str("dav_before", "")
    /** Сколько последних версий хранить на сервере; 1 — один файл, который каждый раз перезаписывается. */
    var davKeep by int("dav_keep", 10)

    var syncRepeat by str("sync_repeat", Repeat.OFF.name)
    /** По умолчанию — будни (Calendar: 1 = воскресенье … 7 = суббота). */
    var syncDays by int("sync_days", (2..6).sumOf { Schedule.bit(it) })
    var syncEvery by int("sync_every", 3)
    var syncHour by int("sync_hour", 21)
    var syncMinute by int("sync_minute", 0)
    var syncAnchor by long("sync_anchor", 0L)
    var syncWifi by bool("sync_wifi", false)
    /** Уведомлять о новых обновлениях приложений после плановой отправки; [updNotified] — о каких уже сообщали ("пакет:тег"). */
    var updNotify by bool("upd_notify", false)
    var updNotified: Set<String>
        get() = sp.getStringSet("upd_notified", null)?.toSet() ?: emptySet()
        set(v) = sp.edit().putStringSet("upd_notified", HashSet(v)).apply()

    fun schedule() = Schedule(runCatching { Repeat.valueOf(syncRepeat) }.getOrDefault(Repeat.OFF),
        syncHour, syncMinute, syncDays, syncEvery, syncAnchor)

    fun setSchedule(s: Schedule) {
        sp.edit().putString("sync_repeat", s.repeat.name).putInt("sync_days", s.days).putInt("sync_every", s.every)
            .putInt("sync_hour", s.hour).putInt("sync_minute", s.minute).putLong("sync_anchor", s.anchor).apply()
    }

    /** Когда запланирована следующая отправка (0 — не запланирована) и чем закончилась последняя. */
    var syncNext by long("sync_next", 0L)
    var syncLast by long("sync_last", 0L)
    var syncOk by bool("sync_ok", false)
    var syncMsg by str("sync_msg", "")
    /** Каталог ссылок (sources.json); пустой адрес — каталог выключен. По умолчанию выключен, пока пользователь не ответил на вопрос. */
    var catalogUrl by str("catalog_url", "")
    /** Пользователь уже выбирал: адрес записан (даже пустой). Тогда вопрос про каталог не задаём. */
    val catalogChosen get() = sp.contains("catalog_url")
    var catalogFetched by long("catalog_fetched", 0L)
    var catalogFetchedUrl by str("catalog_fetched_url", "")
    var catalogEtag by str("catalog_etag", "")
    /** Of the table of F-Droid's categories on this phone ([FdroidCategories]): to ask the server only for a newer one. */
    var fdroidEtag by str("fdroid_etag", "")
    /** Свои ссылки изменены, но ещё не отправлены на WebDAV; когда последний раз сливали с сервером. */
    var linksDirty by bool("links_dirty", false)
    var linksSynced by long("links_synced", 0L)

    /** Плановая отправка ещё не состоялась (пропущена, не было сети, ошибка) — выполнить при первой возможности. */
    var syncPending by bool("sync_pending", false)

    private fun bool(key: String, def: Boolean) = object : ReadWriteProperty<Any?, Boolean> {
        init { kinds[key] = PrefKind.BOOL }
        override fun getValue(thisRef: Any?, property: KProperty<*>) = sp.getBoolean(key, def)
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Boolean) =
            sp.edit().putBoolean(key, value).apply()
    }

    private fun int(key: String, def: Int) = object : ReadWriteProperty<Any?, Int> {
        init { kinds[key] = PrefKind.INT }
        override fun getValue(thisRef: Any?, property: KProperty<*>) = sp.getInt(key, def)
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Int) =
            sp.edit().putInt(key, value).apply()
    }

    private fun long(key: String, def: Long) = object : ReadWriteProperty<Any?, Long> {
        init { kinds[key] = PrefKind.LONG }
        override fun getValue(thisRef: Any?, property: KProperty<*>) = sp.getLong(key, def)
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Long) =
            sp.edit().putLong(key, value).apply()
    }

    private fun str(key: String, def: String) = object : ReadWriteProperty<Any?, String> {
        init { kinds[key] = PrefKind.TEXT }
        override fun getValue(thisRef: Any?, property: KProperty<*>) = sp.getString(key, def) ?: def
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: String) =
            sp.edit().putString(key, value).apply()
    }
}
