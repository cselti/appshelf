package io.github.xtratter.appshelf

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build

/** Установленные приложения из PackageManager. */
object Apps {
    /** Меньше стольких изменившихся приложений опрашиваем прямо в этом потоке — пул потоков дороже. */
    private const val INLINE = 8

    /**
     * Number of the rules by which [info] reads an app. Raise it when they or the fields change: unchanged apps come from
     * the cache and would keep what the old rules found.
     */
    private const val RULES = 2

    /**
     * Запись из [known], если приложение с тех пор не менялось (тот же [lastUpdate] и [versionCode]) — тогда название
     * и источник не спрашиваем у системы заново; null — читать заново.
     */
    fun reusable(known: Map<String, AppInfo>, pkg: String, lastUpdate: Long, versionCode: Long): AppInfo? =
        known[pkg]?.takeIf { it.lastUpdate == lastUpdate && it.versionCode == versionCode }

    /**
     * The [app] from the cache with the [category] of today: a store can set or change it without an update of the app,
     * so [reusable] does not notice. Reading it costs nothing, the list of packages already has it.
     */
    fun withCategory(app: AppInfo, category: Category?): AppInfo = if (app.category == category) app else app.copy(category = category)

    /** What Android says now about the kind of the app. */
    @Suppress("DEPRECATION")   // FLAG_IS_GAME: older apps say only this
    private fun categoryOf(ai: ApplicationInfo?): Category? =
        if (ai == null) null else Category.of(ai.category, ai.flags and ApplicationInfo.FLAG_IS_GAME != 0)

    /** The size of the [files] together, in bytes; one that cannot be read counts as 0. */
    internal fun sizeOf(files: List<String>): Long = files.sumOf { java.io.File(it).length() }

    /** The APK of the app and, if it is installed in several parts, the others. Any app may see their size, without a permission. */
    private fun apkFiles(ai: ApplicationInfo): List<String> = listOfNotNull(ai.sourceDir) + ai.splitSourceDirs?.filterNotNull().orEmpty()

    /**
     * The installer and the initiator to keep for an app, from what Android reports (empty — nothing). The initiator stays
     * only if it says more than the installer: a store starts its installations itself, and the package installer of Android
     * does not tell where the file came from. For adb there is no installer, only the initiator com.android.shell since
     * Android 14 (before — nothing at all): it takes the place of the installer, because the app came from an APK file.
     */
    fun origin(installer: String, initiator: String): Pair<String, String> = when {
        initiator in Source.PACKAGE_INSTALLERS -> installer.ifEmpty { initiator } to ""
        initiator == installer -> installer to ""
        else -> installer to initiator
    }

    /**
     * All apps; system ones without updates from a store are marked with [AppInfo.system].
     * [reuse] — take what is known of unchanged apps from the cache file and do not read it again (that is most of the work); the
     * others, and all of them after a change of the language, the firmware or the [RULES], are read.
     */
    fun load(ctx: Context, reuse: Boolean = false): List<AppInfo> {
        val t0 = android.os.SystemClock.elapsedRealtime()
        val pm = ctx.packageManager
        val list = if (Build.VERSION.SDK_INT >= 33) pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0))
        else @Suppress("DEPRECATION") pm.getInstalledPackages(0)
        // The stamp speaks only of the file: a list in memory may be from before it was written, with what older rules have read. First
        // the stamp and then the list, because saveCache writes them the other way round
        val known = if (reuse && stampFile(ctx).readTextOrNull() == stamp()) cached(ctx).orEmpty().associateBy { it.pkg } else emptyMap()
        val out = arrayOfNulls<AppInfo>(list.size)
        val todo = ArrayList<Int>()
        for ((i, p) in list.withIndex()) {
            val same = reusable(known, p.packageName, p.lastUpdateTime, versionCodeOf(p))
            if (same != null) out[i] = withCategory(same, categoryOf(p.applicationInfo)) else todo += i
        }
        // название и источник — отдельный запрос к системе на каждое приложение; много — опрашиваем в несколько потоков
        if (todo.size <= INLINE) for (i in todo) out[i] = info(pm, list[i])
        else {
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
            val pool = java.util.concurrent.Executors.newFixedThreadPool(threads)
            try {
                val futures = todo.map { i -> pool.submit<AppInfo?> { info(pm, list[i]) } }
                for ((k, i) in todo.withIndex()) out[i] = futures[k].get()
            } finally {
                pool.shutdown()
            }
        }
        val apps = out.filterNotNull()
        android.util.Log.d("AppShelf", "load: ${list.size} apps, ${todo.size} read, ${apps.count { it.category != null }} with a category, " +
            "${android.os.SystemClock.elapsedRealtime() - t0} ms")
        return apps
    }

    private fun versionCodeOf(p: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else @Suppress("DEPRECATION") p.versionCode.toLong()

    /** What must be the same for the saved names and sources to be still right: the language, the firmware and the [RULES]. */
    private fun stamp() = java.util.Locale.getDefault().toLanguageTag() + "|" + Build.FINGERPRINT + "|" + RULES

    private fun stampFile(ctx: Context) = java.io.File(ctx.cacheDir, "apps.stamp")

    private fun java.io.File.readTextOrNull(): String? = runCatching { readText() }.getOrNull()

    private fun cacheFile(ctx: Context) = java.io.File(ctx.cacheDir, "apps.json")

    /** Список с прошлого запуска — чтобы показать его сразу, пока свежий собирается в фоне. */
    fun cached(ctx: Context): List<AppInfo>? = runCatching {
        val a = org.json.JSONArray(cacheFile(ctx).readText())
        (0 until a.length()).map { i -> fromRow(a.getJSONArray(i)) }
    }.getOrNull()

    fun saveCache(ctx: Context, apps: List<AppInfo>) {
        val a = org.json.JSONArray()
        for (x in apps) a.put(row(x))
        runCatching { cacheFile(ctx).writeText(a.toString()); stampFile(ctx).writeText(stamp()) }
    }

    /** One app in the cache file: the place of a value says what it is, so new ones go to the end. */
    internal fun row(x: AppInfo): org.json.JSONArray = org.json.JSONArray().put(x.label).put(x.pkg).put(x.versionName).put(x.versionCode)
        .put(x.installer).put(x.initiator).put(x.firstInstall).put(x.lastUpdate).put(x.system).put(x.category?.id.orEmpty()).put(x.size)

    /** The app of a [row]. A file from an older version has fewer values: no category or size then, until the next load. */
    internal fun fromRow(o: org.json.JSONArray) = AppInfo(o.getString(0), o.getString(1), o.getString(2), o.getLong(3), o.getString(4),
        o.getString(5), o.getLong(6), o.getLong(7), o.getBoolean(8), Category.byId(o.optString(9)), o.optLong(10))

    fun isInstalled(ctx: Context, pkg: String): Boolean = try {
        if (Build.VERSION.SDK_INT >= 33) ctx.packageManager.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
        else @Suppress("DEPRECATION") ctx.packageManager.getPackageInfo(pkg, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    private fun info(pm: PackageManager, p: PackageInfo): AppInfo? {
        val ai = p.applicationInfo ?: return null
        val system = ai.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        var installer = ""
        var initiator = ""
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                val s = pm.getInstallSourceInfo(p.packageName)
                installer = s.installingPackageName.orEmpty()
                initiator = s.initiatingPackageName.orEmpty()
            } else {
                @Suppress("DEPRECATION")
                installer = pm.getInstallerPackageName(p.packageName).orEmpty()
            }
        } catch (e: Exception) {
            // пакет удалили во время сканирования — источник просто неизвестен
        }
        val (installedBy, startedBy) = origin(installer, initiator)
        return AppInfo(
            label = ai.loadLabel(pm).toString().trim().ifEmpty { p.packageName },
            pkg = p.packageName,
            versionName = p.versionName.orEmpty(),
            versionCode = versionCodeOf(p),
            installer = installedBy,
            initiator = startedBy,
            firstInstall = p.firstInstallTime,
            lastUpdate = p.lastUpdateTime,
            system = system,
            category = categoryOf(ai),
            size = sizeOf(apkFiles(ai)),
        )
    }

    /** Название приложения по пакету (для «через Telegram»); если не установлено — сам пакет. */
    fun labelOf(ctx: Context, pkg: String): String = try {
        val pm = ctx.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: PackageManager.NameNotFoundException) {
        pkg
    }

    /** The list to save, see [ListFile.chosen]; [only] — just these packages (a selection). */
    fun snapshot(ctx: Context, all: List<AppInfo>, prefs: Prefs, only: Set<String>? = null): Snapshot {
        val (book, limit) = TagStore.chosen(ctx, prefs)
        val tagged = book.withAny(limit)
        val apps = ListFile.chosen(all, prefs.showSystem, prefs.excluded, only, tagged, prefs.saveSkipped)
        val partial = only == null && tagged != null && apps.size < ListFile.chosen(all, prefs.showSystem, prefs.excluded).size
        val mine = LinkStore.mine(ctx)
        val links = apps.mapNotNull { a -> mine[a.pkg]?.takeIf { it.links.isNotEmpty() }?.let { a.pkg to it } }.toMap()
        val tags = apps.mapNotNull { a -> book.apps[a.pkg]?.let { a.pkg to it } }.toMap()
        return Snapshot(System.currentTimeMillis(), device(ctx), ListFile.sorted(apps), links, tags,
            if (partial) limit else emptyList(), ReviewStore.book(ctx).only(apps.mapTo(HashSet()) { it.pkg }))
    }

    private fun model(): String {
        val maker = Build.MANUFACTURER.replaceFirstChar { it.uppercase() }
        return if (Build.MODEL.startsWith(Build.MANUFACTURER, ignoreCase = true)) Build.MODEL else "$maker ${Build.MODEL}"
    }

    /** Имя устройства из настроек или торговое название («POCO F3») — оно понятнее кода модели («M2012K11AG»). */
    private fun deviceName(ctx: Context): String {
        val name = try {
            android.provider.Settings.Global.getString(ctx.contentResolver, android.provider.Settings.Global.DEVICE_NAME)
        } catch (e: Exception) {
            null
        }?.trim().orEmpty()
        if (name.isNotEmpty() && !name.equals(Build.MODEL, true) && !name.equals(model(), true)) return name
        // иначе — торговое название, которое производитель прописал в прошивке («POCO F3»)
        return listOf("ro.product.marketname", "ro.product.vendor.marketname", "ro.config.marketing_name")
            .map { prop(it).trim() }.firstOrNull { it.isNotEmpty() && !it.equals(Build.MODEL, true) }.orEmpty()
    }

    /** Системное свойство Android; пустая строка, если его нет или прочитать не дали. */
    private fun prop(key: String): String = try {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, key) as String
    } catch (e: Throwable) {
        ""
    }

    /** Модель телефона и версия Android — подпись к сохранённому списку. */
    fun device(ctx: Context): String {
        val name = deviceName(ctx)
        val phone = if (name.isEmpty()) model() else "$name (${Build.MODEL})"
        return "$phone · Android ${Build.VERSION.RELEASE}"
    }

    /** Короткое имя телефона для имени файла: «POCO F3», без символов, которые не любят файловые системы. */
    fun shortName(ctx: Context): String =
        ListFile.safeName(deviceName(ctx).ifEmpty { model() }).ifEmpty { "phone" }
}
