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
    private val LIST = Regex("AppShelf-(.+?)(?:_\\d{4}-\\d{2}-\\d{2}_\\d{6}|_new)?\\.json")
    /** A date: the user has saved the list by hand ([ListFile.fileName]). «-edited»: a copy with changes ([ListEdit.copyName]). */
    private val BY_HAND = Regex("\\d{4}-\\d{2}-\\d{2}.*|.*-edited(?: \\(\\d+\\))?")
    /** Syncthing renames one of two versions of a file that were written at the same time. */
    private val CONFLICT = Regex(".*\\.sync-conflict-\\d{8}-\\d{6}-[^.]*\\.[^.]*")

    /** The phone that the local backup has written the list [name] on; null — it is another file. */
    fun phone(name: String): String? =
        if (name.startsWith(SETTINGS) || ListFile.isSelection(name) || CONFLICT.matches(name)) null
        else LIST.matchEntire(name)?.groupValues?.get(1)?.takeUnless { BY_HAND.matches(it) }

    private val STAMP = Regex(".*_(\\d{4}-\\d{2}-\\d{2}_\\d{6})\\.json")

    /**
     * When the version [name] of a list was saved, by the clock of its phone; null — the name does not say it. It is better than the date of the
     * file, which may be when a sync app has copied it here.
     */
    fun savedAt(name: String, tz: TimeZone = TimeZone.getDefault()): Long? = STAMP.matchEntire(name)?.let {
        runCatching { SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.ROOT).apply { timeZone = tz }.parse(it.groupValues[1])?.time }.getOrNull()
    }

    /** Could [name] be a list, of a phone or saved by hand? */
    fun isList(name: String): Boolean = (name.endsWith(".json", true) || name.endsWith(".csv", true)) && name != LINKS &&
        !name.startsWith(SETTINGS) && !(name.startsWith("links.") && CONFLICT.matches(name))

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
 * list yet would be taken for missing and written a second time: so wait for it, and rather fail than return only a part.
 */
internal fun folderFiles(ctx: Context, tree: Uri): List<FolderFile> {
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_SIZE, Document.COLUMN_MIME_TYPE)
    for (attempt in 1..20) {
        if (attempt > 1) Thread.sleep(500)
        val c = ctx.contentResolver.query(children, columns, null, null, null) ?: throw FileNotFoundException(ctx.getString(R.string.lb_e_folder))
        c.use {
            c.extras?.getString(DocumentsContract.EXTRA_ERROR)?.let { throw IOException(it) }
            if (c.extras?.getBoolean(DocumentsContract.EXTRA_LOADING) == true) return@use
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
    override val me get() = LocalBackup.phoneName(Apps.shortName(ctx))

    private fun doc(id: String) = DocumentsContract.buildDocumentUriUsingTree(tree, id)
    private fun files() = folderFiles(ctx, tree)
    private fun of(phone: String, f: FolderFile) = PlaceFile(phone, f.name, FolderFiles.savedAt(f.name) ?: f.modified, f.size, doc(f.id).toString())

    override fun lists() = files().filter { FolderFiles.isList(it.name) }.map { of(FolderFiles.phone(it.name).orEmpty(), it) }
    override fun settings() = files().mapNotNull { f -> FolderFiles.settingsPhone(f.name)?.let { of(it, f) } }
    override fun read(f: PlaceFile) = text(Uri.parse(f.key))
    override fun origin(f: PlaceFile, format: Format?) = ListOrigin.File(f.key, f.name, format)

    override fun saveSettings(text: String): String {
        val name = FolderFiles.settingsName(me)
        write(name, text)
        return ctx.getString(R.string.saved_to, name)
    }

    override fun links() = files().firstOrNull { it.name == FolderFiles.LINKS }?.let { text(doc(it.id)) }.orEmpty()
    override fun saveLinks(text: String) = write(FolderFiles.LINKS, text)
    override fun error(e: Throwable) = LocalBackup.error(ctx, e as? Exception ?: Exception(e))

    private fun text(uri: Uri) = (ctx.contentResolver.openInputStream(uri) ?: throw IOException(ctx.getString(R.string.lb_e_open)))
        .use { it.readBytes().toString(Charsets.UTF_8) }

    private fun write(name: String, text: String) {
        val cr = ctx.contentResolver
        val there = files().firstOrNull { it.name == name }?.let { doc(it.id) }
        val uri = there ?: DocumentsContract.createDocument(cr, doc(DocumentsContract.getTreeDocumentId(tree)), Format.JSON.mime, name)
            ?: throw IOException(ctx.getString(R.string.lb_e_create, name))
        try {
            (cr.openOutputStream(uri, "wt") ?: throw IOException(ctx.getString(R.string.lb_e_open))).use { it.write(text.toByteArray()) }
        } catch (e: Exception) {
            if (there == null) runCatching { DocumentsContract.deleteDocument(cr, uri) }   // no empty file
            throw e
        }
    }
}
