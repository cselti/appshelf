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
 * folder and, if the user wants it, in the folder of the local backup is shared by all phones ([Place]); it also has the notes, ratings and favourites ([ReviewStore]), because older versions look for notes there;
 * the catalog — sources.json from GitHub (the address can be changed in the settings), with a copy on the phone.
 * Own links always come before the catalog.
 */
object LinkStore {
    const val DEFAULT_CATALOG = "https://raw.githubusercontent.com/Xtratter/appshelf-sources/main/sources.json"
    private const val DAY = 24 * 60 * 60 * 1000L

    /** One sync at a time: otherwise an older one could overwrite what a newer one has sent. Not the lock of the store, which the screen needs. */
    private val syncing = Any()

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

    /** Replace the user's own links of the app, then share them in the background. */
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
    fun shared(ctx: Context): Boolean = Places.shared(ctx).isNotEmpty()

    /** Links, a note, a rating or a favourite were changed on this phone: share them in the background. */
    internal fun changed(ctx: Context) {
        Prefs(ctx).linksDirty = true
        syncSoon(ctx)
    }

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

    // ---------- the server and the folder of the local backup ----------

    /**
     * Merge own links, notes, ratings and favourites with links.json in all [places] and write the result to both sides. Only in the
     * background. A place that cannot be read or written is left out until the next time; so is one whose links.json is damaged or from another
     * program, and the user is told: it may be the only copy of something.
     */
    internal fun sync(ctx: Context, places: List<Place>) {
        synchronized(syncing) {
            val p = Prefs(ctx)
            val before = mine(ctx) to ReviewStore.book(ctx)
            // everything is read first, so that what one place brings gets to the others at once
            val found = places.mapNotNull { place ->
                val text = runCatching { place.links() }.getOrElse { tellFailed(p, place, it); return@mapNotNull null }
                val theirs = parse(text)
                tellBad(p, place, theirs == null)
                theirs?.let { place to it }
            }
            if (found.isEmpty()) return
            // first what a sync app has put aside, so that links.json wins where the dates are equal
            val aside = found.flatMap { (place, _) -> runCatching { place.linksConflicts() }.getOrDefault(emptyList()) }.mapNotNull(::parse)
            for ((links, reviews) in aside + found.map { it.second }) {
                import(ctx, links)
                // not saved here (the storage is full): then they must not disappear from the other places either
                if (!ReviewStore.import(ctx, reviews)) throw IOException("reviews.json")
            }
            val myLinks = mine(ctx)
            val myReviews = ReviewStore.book(ctx)
            val done = found.filter { (place, theirs) ->
                val r = runCatching { if (theirs != myLinks to myReviews) place.saveLinks(Links.writeMine(myLinks, myReviews)) }
                tellFailed(p, place, r.exceptionOrNull())
                r.isSuccess
            }.map { it.first }
            if (done.any { it is ServerPlace }) {
                // what was changed meanwhile has not been sent yet
                if (mine(ctx) == myLinks && ReviewStore.book(ctx) == myReviews) p.linksDirty = false
                p.linksSynced = System.currentTimeMillis()
            } else if (before != myLinks to myReviews) p.linksDirty = true   // from the folder: the server does not have it yet
            if (before != myLinks to myReviews) refreshList()
        }
    }

    /** What a links.json says; empty for an empty one, null — it is not one of AppShelf, or damaged. */
    private fun parse(text: String): Pair<Map<String, LinkEntry>, ReviewBook>? = runCatching { Links.parseMine(text) to Links.parseReviews(text) }.getOrNull()

    /** Remember for the status lines whether the links.json of the [place] cannot be used. */
    private fun tellBad(p: Prefs, place: Place, bad: Boolean) {
        if (place is ServerPlace) { if (p.davLinksBad == bad) return; p.davLinksBad = bad }
        else { if (p.localLinksBad == bad) return; p.localLinksBad = bad }
        refreshScreen()
    }

    /** Remember for the status line that sharing through the folder has failed with [e]; null — it works. Of the server its own sends tell. */
    private fun tellFailed(p: Prefs, place: Place, e: Throwable?) {
        if (place !is FolderPlace) return
        val since = e?.let { place.failedSince(it, p.localShareSince) } ?: 0L
        val msg = e?.let(place::error).orEmpty()
        if (since == p.localShareSince && msg == p.localShareMsg) return
        p.localShareSince = since; p.localShareMsg = msg
        refreshScreen()
    }

    /** When the screen opens: the folder always, because it costs nothing; the server if there is something to send, now and then, or if [force]. */
    internal fun syncDue(ctx: Context, force: Boolean) {
        val p = Prefs(ctx)
        val server = Places.server(ctx)?.takeIf { force || p.linksDirty || p.davLinksBad || System.currentTimeMillis() - p.linksSynced > 6 * 60 * 60 * 1000L }
        sync(ctx, listOfNotNull(server, Places.sharedFolder(ctx)))
    }

    private fun syncSoon(ctx: Context) {
        val app = ctx.applicationContext
        if (Places.shared(app).isEmpty()) return
        Thread { runCatching { sync(app, Places.shared(app)) } }.start()   // if it fails, the next start tries again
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
