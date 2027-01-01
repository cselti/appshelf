package io.github.xtratter.appshelf

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.FileNotFoundException
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * What the files in the folder of the local backup are, by their names: the lists of several phones ([LocalBackup.baseName]), their settings,
 * links.json, and whatever else the user has put there. No Android dependencies, covered by unit tests.
 */
internal object FolderFiles {
    const val LINKS = "links.json"
    private const val SETTINGS = "AppShelf-settings-"
    /** With the date of a version, or the safety copy, which may be the only good one after a save that failed. */
    private val LIST = Regex("AppShelf-(.+?)(?:_\\d{4}-\\d{2}-\\d{2}_\\d{6}| \\(new\\))?\\.json")
    /** A date: the user has saved the list by hand ([ListFile.fileName]). «-edited»: a copy with changes ([ListEdit.copyName]). */
    private val BY_HAND = Regex("\\d{4}-\\d{2}-\\d{2}.*|(?:.*-)?edited(?: \\(\\d+\\))?")
    /** Syncthing renames one of two versions of a file that were written at the same time. */
    private val CONFLICT = Regex(".*\\.sync-conflict-\\d{8}-\\d{6}-[^.]*\\.[^.]*")

    /** The phone that the local backup has written the list [name] on; null — it is another file, also a copy like «AppShelf-POCO F3 (1).json»: no phone has such a name. */
    fun phone(name: String): String? =
        if (name.startsWith(SETTINGS) || ListFile.isSelection(name) || CONFLICT.matches(name)) null
        else LIST.matchEntire(name)?.groupValues?.get(1)?.takeUnless { BY_HAND.matches(it) || ListFile.safeName(it) != it }

    private val STAMP = Regex(".*_(\\d{4}-\\d{2}-\\d{2}_\\d{6})\\.json")

    /**
     * When the version [name] of a list was saved, by the clock of its phone; null — the name does not say it. It is better than the date of the
     * file, which may be when a sync app has copied it here.
     */
    fun savedAt(name: String, tz: TimeZone = TimeZone.getDefault()): Long? = STAMP.matchEntire(name)?.let {
        runCatching { SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.ROOT).apply { timeZone = tz }.parse(it.groupValues[1])?.time }.getOrNull()
    }

    /** Could [name] be a list, of a phone or saved by hand? */
    fun isList(name: String): Boolean = (name.endsWith(".json", true) || name.endsWith(".csv", true)) && !name.equals(LINKS, true) &&
        !name.startsWith(SETTINGS) && !isLinksConflict(name)

    /** Is [name] a links.json that another one, written at the same time or before it had arrived here, has replaced? */
    fun isLinksConflict(name: String): Boolean = name.startsWith("links.") && CONFLICT.matches(name)

    /** The file called [name] among [files]. Android's shared storage ignores the case, so a name in another case is the same file. */
    fun find(files: List<FolderFile>, name: String): FolderFile? = files.firstOrNull { it.name == name } ?: files.firstOrNull { it.name.equals(name, true) }

    /** Also the name suggested for saving the settings to a file, so a file saved by hand is found here too. */
    fun settingsName(phone: String): String = "$SETTINGS$phone.json"

    /** The phone whose settings are in the file [name]; null — it is another file. */
    fun settingsPhone(name: String): String? =
        name.takeIf { it.startsWith(SETTINGS) && it.endsWith(".json") && !CONFLICT.matches(it) }?.removePrefix(SETTINGS)?.removeSuffix(".json")?.ifEmpty { null }
}

/** A file in a folder chosen in the system picker; [id] is its document ID. */
internal class FolderFile(val id: String, val name: String, val modified: Long, val size: Long)

/**
 * The files in the folder [tree], without the folders in it. The app that has the folder may still be loading it, and a file that is not in the
 * list yet would be taken for missing and written a second time: so wait for it, and rather fail than return only a part. Not if the list
 * need not be [complete]: then what is there now is enough.
 */
internal fun folderFiles(ctx: Context, tree: Uri, complete: Boolean = true): List<FolderFile> {
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_SIZE, Document.COLUMN_MIME_TYPE)
    for (attempt in 1..20) {
        val c = ctx.contentResolver.query(children, columns, null, null, null) ?: throw FileNotFoundException(ctx.getString(R.string.lb_e_folder))
        c.use {
            val extras = c.extras
            if (complete && extras?.getBoolean(DocumentsContract.EXTRA_LOADING) == true) {
                // while the cursor is open: some apps stop loading when it is closed
                if (attempt < 20) Thread.sleep(500)
                return@use
            }
            if (complete) extras?.getString(DocumentsContract.EXTRA_ERROR)?.let { throw IOException(it) }
            val at = columns.map { c.getColumnIndex(it) }   // the app may return other columns than asked for
            fun text(i: Int) = if (at[i] < 0) null else c.getString(at[i])
            fun number(i: Int) = if (at[i] < 0) 0L else c.getLong(at[i])
            val out = ArrayList<FolderFile>()
            while (c.moveToNext()) {
                val id = text(0) ?: continue
                val name = text(1) ?: continue
                if (text(4) != Document.MIME_TYPE_DIR) out += FolderFile(id, name, number(2), number(3))
            }
            return out
        }
    }
    throw IOException(ctx.getString(R.string.lb_e_folder))
}

/** The folder of the local backup: the files of all phones lie side by side and have the name of their phone in theirs ([FolderFiles]). */
internal class FolderPlace(private val ctx: Context, uri: String) : Place {
    private val tree = Uri.parse(uri)
    /** Does another app have the folder, maybe a cloud? */
    val elsewhere = LocalBackup.isElsewhere(tree.authority)
    override val me get() = LocalBackup.phoneName(LocalBackup.device(ctx, Prefs(ctx)))

    private fun doc(id: String) = DocumentsContract.buildDocumentUriUsingTree(tree, id)
    private fun files() = folderFiles(ctx, tree)
    private fun of(phone: String, f: FolderFile) = PlaceFile(phone, f.name, FolderFiles.savedAt(f.name) ?: f.modified, f.size, doc(f.id).toString())

    override fun lists(): List<PlaceFile> {
        val me = me
        val former = Prefs(ctx).localNames
        return files().filter { FolderFiles.isList(it.name) }.map { f ->
            of(FolderFiles.phone(f.name)?.let { LocalBackup.owner(it, FolderFiles.savedAt(f.name) ?: f.modified, me, former) }.orEmpty(), f)
        }
    }
    override fun settings() = files().mapNotNull { f -> FolderFiles.settingsPhone(f.name)?.let { of(it, f) } }
    override fun read(f: PlaceFile): String {
        if (f.size > MAX_FILE) throw TooLarge()
        // Android's own provider says «not below the folder» of a file that is not there any more
        return try { text(Uri.parse(f.key)) } catch (e: IllegalArgumentException) { throw Gone() }
            catch (e: FileNotFoundException) { throw if (elsewhere) e else Gone() }
    }
    override fun origin(f: PlaceFile, format: Format?) = ListOrigin.File(f.key, f.name, format)

    override fun saveSettings(text: String): String {
        val name = FolderFiles.settingsName(me)
        write(name, text)
        return ctx.getString(R.string.saved_to, name)
    }

    /** The links.json as it was read last. */
    private var lastLinks: String? = null
    override fun links() = FolderFiles.find(files(), FolderFiles.LINKS)?.let { text(doc(it.id)) }.orEmpty().also { lastLinks = it }
    override fun linksConflicts() = files().filter { FolderFiles.isLinksConflict(it.name) }.mapNotNull { f -> runCatching { text(doc(f.id)) }.getOrNull() }
    override fun saveLinks(text: String) = write(FolderFiles.LINKS, text, lastLinks)
    /** See [LocalBackup.sharingFailed]. */
    fun failedSince(e: Throwable, since: Long) = LocalBackup.sharingFailed(e, elsewhere, since, System.currentTimeMillis())
    override fun error(e: Throwable) = LocalBackup.error(ctx, e as? Exception ?: Exception(e), elsewhere)

    private fun text(uri: Uri) = (ctx.contentResolver.openInputStream(uri) ?: throw IOException(ctx.getString(R.string.lb_e_read)))
        .use { it.readLimited().toString(Charsets.UTF_8) }

    /** With [expected], only if that is still in the file. There is no lock in a folder, so look at the last moment. */
    private fun write(name: String, text: String, expected: String? = null) {
        val cr = ctx.contentResolver
        val there = FolderFiles.find(files(), name)?.let { doc(it.id) }
        // "wt" empties the file first: then it is written back if something goes wrong
        val old = there?.let { if (expected != null) text(it) else runCatching { text(it) }.getOrNull() }
        if (expected != null && old.orEmpty() != expected) throw Changed()
        val uri = there ?: DocumentsContract.createDocument(cr, doc(DocumentsContract.getTreeDocumentId(tree)), Format.JSON.mime, name)
            ?: throw IOException(ctx.getString(R.string.lb_e_create, name))
        try {
            // under another name it would never be found again, and every time one more would be made
            if (there == null && nameOf(uri)?.equals(name, true) == false) throw IOException(ctx.getString(R.string.lb_e_create, name))
            (cr.openOutputStream(uri, "wt") ?: throw IOException(ctx.getString(R.string.lb_e_open))).use { it.write(text.toByteArray()) }
        } catch (e: Exception) {
            if (there == null) runCatching { DocumentsContract.deleteDocument(cr, uri) }   // no empty file
            else if (old != null) runCatching { cr.openOutputStream(there, "wt")?.use { it.write(old.toByteArray()) } }
            throw e
        }
    }

    /** The name that the document [uri] got; null — not known. */
    private fun nameOf(uri: Uri): String? = runCatching {
        ctx.contentResolver.query(uri, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()
}
