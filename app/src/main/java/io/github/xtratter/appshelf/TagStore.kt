package io.github.xtratter.appshelf

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale

/**
 * Where tags are kept: tags.json on the phone. Not in links.json: there one date covers the whole entry of an app, so
 * a note changed on another phone would replace the tags too, and older versions of AppShelf would drop them.
 */
object TagStore {
    private var book: TagBook? = null
    /** The language that the tags of [book] are sorted for: the user may change it while the process is alive. */
    private var locale: Locale? = null
    /** The file is there but cannot be read. It is not overwritten: the first change of tags moves it aside. */
    private var damaged = false
    private var told = false

    private fun file(ctx: Context) = File(ctx.filesDir, "tags.json")

    @Synchronized
    fun book(ctx: Context): TagBook {
        val b = book ?: read(file(ctx))
        val now = Locale.getDefault()
        return (if (locale == now) b else b.copy(tags = Tags.sorted(b.tags))).also { book = it; locale = now }
    }

    private fun read(f: File): TagBook = try {
        if (f.exists()) Tags.parse(f.readText().also { require(it.isNotBlank()) { "empty file" } }) else TagBook()
    } catch (e: Exception) {
        damaged = true
        TagBook()
    }

    /** Is there something to tell the user about a damaged file? True only once while the process is alive. */
    @Synchronized
    fun tellDamaged(ctx: Context): Boolean {
        book(ctx)
        return (damaged && !told).also { if (it) told = true }
    }

    /**
     * Replace the book with what [edit] makes of it; [edit] also gets the time of the change. False — it could not be
     * written (the storage is full): then nothing changes in memory either, so that trying again writes it.
     */
    @Synchronized
    fun change(ctx: Context, edit: (TagBook, Long) -> TagBook): Boolean {
        val old = book(ctx)
        val new = edit(old, System.currentTimeMillis())
        if (new == old) return true
        val f = file(ctx)
        val tmp = File(f.path + ".tmp")
        try {
            // on the disk before the rename: otherwise a power cut could leave an empty file
            FileOutputStream(tmp).use { it.write(Tags.write(new).toByteArray()); it.fd.sync() }
        } catch (e: IOException) {
            tmp.delete()
            return false
        }
        if (damaged && !f.renameTo(File(f.path + ".damaged"))) return false
        damaged = false
        if (!tmp.renameTo(f)) return false
        book = new
        return true
    }

    /**
     * [Tags.put], together with the choice of tags for the saved list. A backup must not see the new name without the
     * choice, or the limit would seem to be off: so both change under one lock, and before the rename the choice has both
     * names on disk, in case the process is killed halfway.
     */
    @Synchronized
    fun put(ctx: Context, old: String?, name: String, color: Int): Boolean {
        val p = Prefs(ctx)
        val was = p.saveTags
        val chosen = if (old == null) was else Tags.replaced(was, old, name)
        if (chosen != was) p.commitSaveTags(was + chosen)
        val ok = change(ctx) { b, now -> Tags.put(b, old, name, color, now) }
        if (chosen != was) p.saveTags = if (ok) chosen else was
        return ok
    }

    /** The book and the names of the tags that make the saved list, as they are at the same moment; none — it is made of the ticked apps. */
    @Synchronized
    fun chosen(ctx: Context, p: Prefs): Pair<TagBook, List<String>> =
        book(ctx).let { b -> b to if (p.saveByTags) b.known(p.saveTags).map { it.name } else emptyList() }
}
