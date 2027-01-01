package io.github.xtratter.appshelf

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Where links to sources are kept:
 * the user's own — links.json on the phone and a copy in every saved list. The file with the same name in the main WebDAV
 * folder is shared by all phones; it also has the notes, ratings and favourites ([ReviewStore]), because older versions look for notes there;
 * the catalog — sources.json from GitHub (the address can be changed in the settings), with a copy on the phone.
 * Own links always come before the catalog.
 */
object LinkStore {
    const val DEFAULT_CATALOG = "https://raw.githubusercontent.com/Xtratter/appshelf-sources/main/sources.json"
    private const val DAV_FILE = "links.json"
    private const val DAY = 24 * 60 * 60 * 1000L

    /** One sync at a time: otherwise an older one could overwrite what a newer one has sent. Not the lock of the store, which the screen needs. */
    private val syncing = Any()

    /** Not kept over a restart: then a sync takes what the server has without a date. */
    private var opened = Opened()
    private var mine: Map<String, LinkEntry>? = null
    private var catalog: Map<String, List<Link>>? = null
    private var catalogKinds: Map<String, Category>? = null

    internal fun mineFile(ctx: Context) = File(ctx.filesDir, "links.json")
    private fun catalogFile(ctx: Context) = File(ctx.filesDir, "catalog.json")

    @Synchronized
    fun mine(ctx: Context): Map<String, LinkEntry> = mine ?: runCatching {
        Links.parseMine(mineFile(ctx).takeIf { it.exists() }?.readText().orEmpty())
    }.getOrDefault(emptyMap()).also { mine = it }

    @Synchronized
    fun catalog(ctx: Context): Map<String, List<Link>> = catalog ?: runCatching {
        Links.parseCatalog(catalogFile(ctx).readText())
    }.getOrDefault(emptyMap()).also { catalog = it }

    /** What kind the apps are according to the catalog; empty while the catalog is off. It comes with the same file as the links. */
    @Synchronized
    fun catalogCategories(ctx: Context): Map<String, Category> = catalogKinds ?: runCatching {
        Links.parseCatalogCategories(catalogFile(ctx).readText())
    }.getOrDefault(emptyMap()).also { catalogKinds = it }

    /** Свои ссылки приложения (без удалённых). */
    fun get(ctx: Context, pkg: String): List<Link> = mine(ctx)[pkg]?.links.orEmpty()

    /** Все ссылки приложения: свои, затем из каталога; второе — «из каталога». */
    fun forApp(ctx: Context, pkg: String) = Links.combined(mine(ctx)[pkg]?.links, catalog(ctx)[pkg])

    /** What a link is called: its label, or what kind of link it is. */
    fun name(ctx: Context, l: Link): String = l.label.ifBlank { ctx.getString(Links.kind(l.url).title) }

    /** Заменить свои ссылки приложения; затем — отправить на WebDAV в фоне. */
    fun set(ctx: Context, pkg: String, links: List<Link>) {
        synchronized(this) { mine(ctx).let { m -> save(ctx, m + (pkg to LinkEntry(Entry.next(m[pkg], System.currentTimeMillis()), links))) } }
        changed(ctx)
    }

    /** Remove the user's own links of the apps [pkgs]; the caller sends it ([changed]). False — it could not be saved. */
    @Synchronized
    internal fun clear(ctx: Context, pkgs: Collection<String>): Boolean {
        val old = mine(ctx)
        val new = Links.clear(old, pkgs, System.currentTimeMillis())
        if (new == old) return true
        return try { save(ctx, new); true } catch (e: IOException) { false }
    }

    /** Do other phones get what is changed here? */
    fun shared(ctx: Context): Boolean = Prefs(ctx).davUrl.isNotBlank()

    /** Links, a note, a rating or a favourite were changed on this phone: send them to WebDAV in the background. */
    internal fun changed(ctx: Context) {
        Prefs(ctx).linksDirty = true
        syncSoon(ctx)
    }

    /** The user has opened the list [s]: its links, notes, ratings and favourites without a date must survive the next sync. */
    @Synchronized
    fun opened(s: Snapshot) { opened = opened.plus(s) }

    /** Ссылки из открытого списка или с сервера — добавить к своим (более новые побеждают). */
    fun import(ctx: Context, other: Map<String, LinkEntry>) {
        if (other.isEmpty()) return
        synchronized(this) {
            val merged = Entry.merge(mine(ctx), other)
            if (merged != mine(ctx)) save(ctx, merged)
        }
    }

    private fun save(ctx: Context, m: Map<String, LinkEntry>) {
        // the notes were here before reviews.json: they stay until they are there
        if (!writeSafely(mineFile(ctx), Links.writeMine(m, ReviewStore.notMoved(ctx)))) throw NotSaved("links.json")
        mine = m
    }

    // ---------- WebDAV ----------

    /** Merge own links, notes, ratings and favourites with links.json on the server and write the result to both sides. Only in the background. */
    fun syncDav(ctx: Context) {
        synchronized(syncing) {
            val p = Prefs(ctx)
            if (p.davUrl.isBlank()) return
            val dav = Sync.dav(p)
            val text = try {
                dav.get(DAV_FILE).toString(Charsets.UTF_8)
            } catch (e: WebDav.HttpError) {
                if (e.code == 404) "" else throw e
            }
            val (links, reviews) = runCatching { Links.parseMine(text) to Links.parseReviews(text) }.getOrDefault(emptyMap<String, LinkEntry>() to ReviewBook())
            val fresh = synchronized(this) { opened }
            import(ctx, Entry.merge(links, fresh.links))
            // not saved here (the storage is full): then they must not disappear from the server either
            if (!ReviewStore.import(ctx, Reviews.merge(reviews, fresh.reviews))) throw IOException("reviews.json")
            val myLinks = mine(ctx)
            val myReviews = ReviewStore.book(ctx)
            if (myLinks != links || myReviews != reviews)
                dav.put(DAV_FILE, Links.writeMine(myLinks, myReviews).toByteArray(Charsets.UTF_8), Format.JSON.mime)
            synchronized(this) { if (opened == fresh) opened = Opened() }
            // what was changed meanwhile has not been sent yet
            if (mine(ctx) == myLinks && ReviewStore.book(ctx) == myReviews) p.linksDirty = false
            p.linksSynced = System.currentTimeMillis()
        }
    }

    private fun syncSoon(ctx: Context) {
        val app = ctx.applicationContext
        if (Prefs(app).davUrl.isBlank()) return
        Thread { runCatching { syncDav(app) } }.start()   // не вышло — попробуем при следующем запуске
    }

    // ---------- каталог ----------

    /** Скачать каталог, если он старше [maxAge] (с проверкой ETag — без изменений файл не качается заново). Только в фоне. */
    fun refreshCatalog(ctx: Context, maxAge: Long = DAY): Boolean {
        val p = Prefs(ctx)
        val url = p.catalogUrl.trim()
        if (url.isEmpty()) {
            synchronized(this) { catalog = emptyMap(); catalogKinds = emptyMap(); catalogFile(ctx).delete() }
            // nothing is there any more: when the catalog is turned on again, it must be downloaded at once
            if (p.catalogFetched != 0L) { p.catalogFetched = 0L; p.catalogFetchedUrl = ""; p.catalogEtag = "" }
            return false
        }
        if (url == p.catalogFetchedUrl && System.currentTimeMillis() - p.catalogFetched < maxAge) return false
        val c = URL(WebDav.encodeUrl(url)).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 20_000
        if (url == p.catalogFetchedUrl && p.catalogEtag.isNotEmpty() && catalogFile(ctx).exists())
            c.setRequestProperty("If-None-Match", p.catalogEtag)
        try {
            when (c.responseCode) {
                304 -> {}
                in 200..299 -> {
                    val text = c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                    val parsed = Links.parseCatalog(text)   // не наш формат — исключение, старую копию не трогаем
                    synchronized(this) {
                        catalogFile(ctx).writeText(text)
                        catalog = parsed
                        catalogKinds = Links.parseCatalogCategories(text)
                    }
                    p.catalogEtag = c.getHeaderField("ETag").orEmpty()
                }
                else -> throw WebDav.HttpError(c.responseCode, c.responseMessage.orEmpty())
            }
        } finally {
            c.disconnect()
        }
        p.catalogFetched = System.currentTimeMillis()
        p.catalogFetchedUrl = url
        return true
    }

    /**
     * The user's own links in the form of the catalog (sources.json), to offer them to it. With the category of an app
     * whose tag has one: that is how the catalog learns the kinds of apps. Only of apps that are in the file for their
     * links: it must not tell more about the user's apps than the links do.
     */
    fun catalogExport(ctx: Context): String = Links.writeCatalog(exported(ctx), exportedKinds(ctx))

    /** What [catalogExport] has: the user's own links by package, and the kind of those apps that a tag tells. */
    fun exported(ctx: Context): Map<String, List<Link>> = mine(ctx).mapValues { it.value.links }.filterValues { it.isNotEmpty() }

    fun exportedKinds(ctx: Context): Map<String, Category> =
        TagStore.book(ctx).let { book -> exported(ctx).keys.mapNotNull { pkg -> book.category(pkg)?.let { pkg to it } }.toMap() }

    // ---------- открыть ----------

    private val OBTAINIUM = listOf("dev.imranr.obtainium", "dev.imranr.obtainium.fdroid")

    private fun obtainium(ctx: Context) = OBTAINIUM.firstOrNull { Apps.isInstalled(ctx, it) }

    /**
     * Открыть ссылку, чтобы установить приложение [pkg]: прямую ссылку на .apk — скачать и установить прямо здесь;
     * если есть Obtainium и он умеет этот сайт — предложить и его.
     */
    fun open(ctx: Context, link: Link, pkg: String? = null, label: String = "") {
        val kind = Links.kind(link.url)
        if (kind == LinkKind.APK && ctx is MainActivity) return ApkInstaller.start(ctx, link.url, pkg, label.ifEmpty { Links.short(link.url) })
        val obt = if (kind.obtainium) obtainium(ctx) else null
        // GitHub: скачать и поставить APK из последнего релиза прямо здесь (ссылка в каталоге не устаревает с версиями)
        val github = ctx is MainActivity && Updates.repoOf(link.url) != null
        if (github && obt == null) return githubApk(ctx as MainActivity, link, pkg, label)
        if (github) {
            AlertDialog.Builder(ctx)
                .setTitle(link.label.ifBlank { ctx.getString(kind.title) } + " · " + Links.short(link.url))
                .setItems(arrayOf(ctx.getString(R.string.lk_github_apk), ctx.getString(R.string.lk_open, ctx.getString(kind.title)),
                    ctx.getString(R.string.lk_obtainium))) { _, i ->
                    when (i) {
                        0 -> githubApk(ctx as MainActivity, link, pkg, label)
                        1 -> view(ctx, Links.installUrl(link.url))
                        else -> view(ctx, "obtainium://add/" + link.url.trim(), obt)
                    }
                }
                .setNegativeButton(R.string.cancel, null)
                .show().also { Ui.glassDialog(it) }
            return
        }
        if (obt == null) return view(ctx, Links.installUrl(link.url))
        AlertDialog.Builder(ctx)
            .setTitle(link.label.ifBlank { ctx.getString(kind.title) } + " · " + Links.short(link.url))
            .setItems(arrayOf(ctx.getString(R.string.lk_open, ctx.getString(kind.title)), ctx.getString(R.string.lk_obtainium))) { _, i ->
                if (i == 0) view(ctx, Links.installUrl(link.url))
                else view(ctx, "obtainium://add/" + link.url.trim(), obt)
            }
            .setNegativeButton(R.string.cancel, null)
            .show().also { Ui.glassDialog(it) }
    }

    /** Найти APK в последнем релизе GitHub и поставить его; нет APK или сети — открыть страницу релизов. */
    private fun githubApk(a: MainActivity, link: Link, pkg: String?, label: String) {
        Toast.makeText(a, R.string.lk_github_looking, Toast.LENGTH_SHORT).show()
        val app = a.applicationContext
        Thread {
            val apk = runCatching { Updates.latestApk(app, link.url) }.getOrNull()
            a.runOnUiThread {
                if (a.isDestroyed) return@runOnUiThread
                if (apk != null) ApkInstaller.start(a, apk, pkg, label.ifEmpty { Links.short(link.url) })
                else {
                    Toast.makeText(a, R.string.lk_github_no_apk, Toast.LENGTH_LONG).show()
                    view(a, Links.installUrl(link.url))
                }
            }
        }.start()
    }

    private fun view(ctx: Context, url: String, pkg: String? = null) {
        try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply { pkg?.let { setPackage(it) } }
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(ctx, R.string.no_store, Toast.LENGTH_SHORT).show()
        }
    }
}
