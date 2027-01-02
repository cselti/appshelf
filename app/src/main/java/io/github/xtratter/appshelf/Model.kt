package io.github.xtratter.appshelf

/**
 * One app in the list.
 * [installer] is the package that installed the app (Google Play, F-Droid…), [initiator] the app that the installation of
 * an APK was started from (a browser, Telegram, a file manager); both may be empty.
 * Dates are milliseconds since 1970 (0 — not known).
 * [category] is what kind of app Android says it is, for suggesting tags. Only an installed app has one: it is read on
 * every load and never written to saved lists.
 * [size] is the size of its APK files in bytes, without the data of the app (0 — not known). It is not in saved lists either.
 * [uninstalled] is when it was uninstalled: only an app that the history knows and the phone does not have any more has it, see [History.gone].
 * [noticed] — that is only when AppShelf noticed it; [archived] — Android has archived it and can get it back. Such an app never gets into a saved list or the cache.
 */
data class AppInfo(
    val label: String,
    val pkg: String,
    val versionName: String = "",
    val versionCode: Long = 0,
    val installer: String = "",
    val initiator: String = "",
    val firstInstall: Long = 0,
    val lastUpdate: Long = 0,
    val system: Boolean = false,
    val category: Category? = null,
    val size: Long = 0,
    val uninstalled: Long = 0,
    val noticed: Boolean = false,
    val archived: Boolean = false,
) {
    val source: Source get() = Source.of(installer, initiator, system)

    /** Was it updated since it was installed? A new installation may have two dates that differ a little. */
    val updated: Boolean get() = lastUpdate > firstInstall + 60_000

    /** The app as it comes back from a saved list: without what is never written to one. */
    fun asSaved(): AppInfo = if (category == null && size == 0L) this else copy(category = null, size = 0)
}

/** Откуда приложение: магазин, APK-файл, предустановлено или неизвестно. */
enum class Source(val title: Int, val color: Int, val stores: List<String> = emptyList()) {
    PLAY(R.string.src_play, 0xFF34A853.toInt(), listOf("com.android.vending")),
    FDROID(R.string.src_fdroid, 0xFF1976D2.toInt(), listOf(
        "org.fdroid.fdroid", "org.fdroid.basic", "com.looker.droidify", "com.machiav3lli.fdroid",
        "in.sunilpaulmathew.izzyondroid", "com.aurora.adroid", "eu.bubu1.fdroidclassic", "nya.kitsunyan.foxydroid",
        "org.fdroid.fdroid.privileged")),   // the last one installs for F-Droid and has no screens
    AURORA(R.string.src_aurora, 0xFF7E57C2.toInt(), listOf("com.aurora.store", "com.aurora.store.nightly", "com.aurora.store.tv")),
    OBTAINIUM(R.string.src_obtainium, 0xFF00897B.toInt(), listOf("dev.imranr.obtainium", "dev.imranr.obtainium.fdroid")),
    /** Installs releases from GitHub and the like. Its links need the repository, so it has no page for a package name ([RestorePlan.hasStorePage]). */
    KOMI(R.string.src_komi, 0xFF26C6DA.toInt(), listOf("zed.rainxch.githubstore")),
    RUSTORE(R.string.src_rustore, 0xFF0077FF.toInt(), listOf("ru.vk.store")),
    GETAPPS(R.string.src_getapps, 0xFFFF6900.toInt(), listOf("com.xiaomi.market", "com.xiaomi.mipicks")),
    GALAXY(R.string.src_galaxy, 0xFF1428A0.toInt(), listOf("com.sec.android.app.samsungapps")),
    APPGALLERY(R.string.src_appgallery, 0xFFCF0A2C.toInt(), listOf("com.huawei.appmarket")),
    AMAZON(R.string.src_amazon, 0xFFFF9900.toInt(), listOf("com.amazon.venezia")),
    ACCRESCENT(R.string.src_accrescent, 0xFFC0CA33.toInt(), listOf("app.accrescent.client")),
    EPIC(R.string.src_epic, 0xFFAB47BC.toInt(), listOf("com.epicgames.portal")),
    APTOIDE(R.string.src_aptoide, 0xFFFE6446.toInt(), listOf("cm.aptoide.pt", "cm.aptoidetv.pt", "com.aptoide.android.aptoidegames")),
    APKPURE(R.string.src_apkpure, 0xFF7CB342.toInt(), listOf("com.apkpure.aegon")),
    /** Installs the files that the user has downloaded from the site of APKMirror, or from anywhere else. */
    APKMIRROR(R.string.src_apkmirror, 0xFFEC407A.toInt(), listOf("com.apkmirror.helper.prod")),
    /** Поставлено самим AppShelf (из резервной копии, по ссылке, из релиза GitHub) — он же может и обновлять. */
    APPSHELF(R.string.src_appshelf, 0xFF5C6BC0.toInt(), listOf("io.github.cselti.appshelf", "io.github.xtratter.appshelf",   // this app and the original one
        "io.github.xtratter.appshelf.help", "io.github.xtratter.appshelf.mdc")),
    APK(R.string.src_apk, 0xFFF9A825.toInt()),
    PREINSTALLED(R.string.src_preinstalled, 0xFF78909C.toInt()),
    OTHER(R.string.src_other, 0xFF8D6E63.toInt()),
    UNKNOWN(R.string.src_unknown, 0xFF9E9E9E.toInt());

    companion object {
        /**
         * What installs APK files that the user opens: the package installers of Android, adb, and apps for it. They are no stores
         * where the app could be found again. The first one stands for all of them in [History.parseOld].
         */
        val PACKAGE_INSTALLERS = setOf(
            "com.android.packageinstaller", "com.google.android.packageinstaller",
            "com.miui.packageinstaller", "com.samsung.android.packageinstaller",
            "com.android.shell",   // adb install
            "com.rosan.installer.x", "com.rosan.installer.x.revived",   // InstallerX
            "com.aefyr.sai", "com.aefyr.sai.fdroid",
            "io.github.muntashirakon.AppManager",
        )

        /**
         * Stores that may pass their APK files to the package installer of Android: Komi Store does by default, Aptoide on some
         * Xiaomi phones. Android may then name the store only as the initiator.
         */
        private val PASS_ON = setOf(KOMI, EPIC, APTOIDE, APKPURE, APKMIRROR)

        /** In place of an installer of which only that is known: a store that AppShelf does not know ([OTHER]). */
        const val SOME_STORE = "?"

        fun of(installer: String, initiator: String, system: Boolean): Source {
            entries.firstOrNull { installer in it.stores }?.let { return it }
            if (installer.isEmpty() || installer in PACKAGE_INSTALLERS) PASS_ON.firstOrNull { initiator in it.stores }?.let { return it }
            return when {
                installer in PACKAGE_INSTALLERS -> APK
                installer.isNotEmpty() -> OTHER
                system -> PREINSTALLED
                initiator.isNotEmpty() -> APK
                else -> UNKNOWN
            }
        }
    }
}

/**
 * Something the user has set for an app: links, tags, a note, a rating, the mark of a favourite. [updated] is when it was changed, 0 — not known
 * (CSV files have no dates). An empty entry with a date means that it was removed, so an older one does not bring it back.
 */
interface Entry {
    val updated: Long

    companion object {
        /**
         * Merge the entries of two sources: for each app the newer one wins, and [b] if the dates are equal or there are none
         * (CSV). [b] is what comes in, from a list or the server: if every phone kept its own one, they would never agree.
         */
        fun <E : Entry> merge(a: Map<String, E>, b: Map<String, E>): Map<String, E> {
            val out = HashMap(a)
            for ((pkg, e) in b) {
                val mine = out[pkg]
                if (mine == null || e.updated >= mine.updated) out[pkg] = e
            }
            return out
        }

        /** Smaller dates are not times of a change but come from [opened]. */
        private const val OPENED = 100_000_000_000L

        /**
         * The date for an entry without one (CSV) from a list opened [now]; [old] is the one of this phone. In seconds, so that it is older than any
         * change made by hand, in milliseconds, and newer than what was opened earlier, on whichever phone: all phones agree on it in a merge.
         */
        fun opened(old: Entry?, now: Long): Long = maxOf(now / 1000, (old?.updated ?: 0).let { if (it < OPENED) it + 1 else 0 })

        /** The date for a change made [now]: later than the entry it replaces even if the clock was moved back, so that the change is not lost in a merge. */
        fun next(old: Entry?, now: Long): Long = maxOf(now, (old?.updated ?: 0) + 1)
    }
}

/** Обновление с GitHub для «Обновить все»: что, откуда скачать, с какой версии на какую. */
data class UpdateItem(val pkg: String, val label: String, val url: String, val from: String, val to: String)
