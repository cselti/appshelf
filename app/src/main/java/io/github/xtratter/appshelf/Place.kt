package io.github.xtratter.appshelf

import android.content.Context

/**
 * A file in a [Place]: of which [phone] it is (empty — the name does not say), its [name], when it was [modified] (0 — not known) and its
 * [size]. The place finds it by [key].
 */
internal class PlaceFile(val phone: String, val name: String, val modified: Long, val size: Long, val key: String)

/**
 * Where several phones keep their lists and share links, notes, ratings and favourites: the WebDAV server or the folder of the local
 * backup. Both name their files in their own way; here they look the same. Everything but [me] and [error] only in the background.
 */
internal interface Place : SharedLinks {
    /** What this phone is called there. */
    val me: String

    /** The lists of all phones, and those that do not say whose they are. */
    fun lists(): List<PlaceFile>
    /** The lists of this phone. */
    fun mine(): List<PlaceFile> = lists().filter { it.phone == me }
    /** The saved app settings, one file per phone. */
    fun settings(): List<PlaceFile>
    /** Throws [Gone] if it is not there any more, and [TooLarge]. */
    fun read(f: PlaceFile): String
    /** Where to write the edits of the list [f]. */
    fun origin(f: PlaceFile, format: Format?): ListOrigin

    /** Save the app settings of this phone; returns the message for the user. */
    fun saveSettings(text: String): String

    /** What went wrong, for the user. */
    fun error(e: Throwable): String
}

/** What is wrong with the file itself, for the user; null — something else. */
internal fun fileError(ctx: Context, e: Throwable): String? = when (e) {
    is Gone -> ctx.getString(R.string.e_gone)
    is TooLarge -> ctx.getString(R.string.e_too_large)
    is NotAList -> ctx.getString(R.string.open_failed)
    else -> null
}

/** Which places are set up on this phone. */
internal object Places {
    fun server(ctx: Context): Place? = if (Prefs(ctx).davUrl.isNotBlank()) ServerPlace(ctx) else null

    fun folder(ctx: Context): Place? =
        LocalBackup.dest(Prefs(ctx))?.takeIf { it.target == LocalBackup.Target.FOLDER }?.let { FolderPlace(ctx, it.uri) }

    fun all(ctx: Context): List<Place> = listOfNotNull(server(ctx), folder(ctx))

    /** The folder, if links, notes, ratings and favourites are shared through it. */
    fun sharedFolder(ctx: Context): Place? = if (Prefs(ctx).localShare) folder(ctx) else null

    /** The places through which links, notes, ratings and favourites are shared. */
    fun shared(ctx: Context): List<Place> = listOfNotNull(server(ctx), sharedFolder(ctx))
}

/** The WebDAV server: a folder for each phone with its lists and settings.json, and links.json beside them. */
internal class ServerPlace(private val ctx: Context) : Place {
    private val p = Prefs(ctx)
    private val dav by lazy { Sync.dav(p) }   // not here: the address may be wrong
    override val me get() = Sync.deviceFolder(ctx, p)

    private fun isList(name: String) = name != LINKS && name != SettingsIO.DAV_FILE && (name.endsWith(".json", true) || name.endsWith(".csv", true))

    private fun files(phone: String, all: List<WebDav.Entry>) =
        all.filter { !it.dir }.map { PlaceFile(phone, it.name, it.modified, it.size, if (phone.isEmpty()) it.name else phone + "/" + it.name) }

    /** Lists in the main folder are from old versions of AppShelf, or the user put them there. */
    override fun lists(): List<PlaceFile> {
        val root = dav.list()
        return (root.filter { it.dir && it.name != "apk" }.flatMap { files(it.name, dav.list(it.name)) } + files("", root)).filter { isList(it.name) }
    }

    /** A phone that has not sent anything yet has no folder; but if the main folder is not there either, the address is wrong. */
    override fun mine(): List<PlaceFile> = try {
        files(me, dav.list(me)).filter { isList(it.name) }
    } catch (e: WebDav.HttpError) {
        if (e.code != 404) throw e
        dav.check()
        emptyList()
    }

    override fun settings() = dav.list().filter { it.dir }.flatMap { d ->
        runCatching { files(d.name, dav.list(d.name)).filter { it.name == SettingsIO.DAV_FILE } }.getOrDefault(emptyList())
    }

    override fun read(f: PlaceFile) = try {
        if (f.size > MAX_FILE) throw TooLarge()
        dav.get(f.key).toString(Charsets.UTF_8)
    } catch (e: WebDav.HttpError) {
        throw if (e.code == 404) Gone() else e
    }
    override fun origin(f: PlaceFile, format: Format?) = ListOrigin.Server(f.key, format)

    override fun saveSettings(text: String): String {
        dav.put(me + "/" + SettingsIO.DAV_FILE, text.toByteArray(), Format.JSON.mime)
        return ctx.getString(R.string.st_uploaded, me)
    }

    private val shared = ServerLinks({ dav }, LINKS)
    override fun links() = shared.links()
    override fun saveLinks(text: String) = shared.saveLinks(text)
    override fun error(e: Throwable) = fileError(ctx, e) ?: Sync.error(ctx, e as? Exception ?: Exception(e))

    private companion object { const val LINKS = "links.json" }
}
