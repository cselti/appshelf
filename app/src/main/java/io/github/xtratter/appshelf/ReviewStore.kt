package io.github.xtratter.appshelf

import android.content.Context
import java.io.File

/**
 * Where notes, ratings and favourites are kept: reviews.json on the phone. In the places that phones share they are in links.json,
 * together with the links, see [LinkStore.sync]. Older versions had the notes in links.json on the phone too: they are moved from there.
 */
object ReviewStore {
    private var book: ReviewBook? = null
    /** The file is there but cannot be read. It is not overwritten: the first change moves it aside. */
    private var damaged = false
    private var told = false

    private fun file(ctx: Context) = File(ctx.filesDir, "reviews.json")

    @Synchronized
    fun book(ctx: Context): ReviewBook = book ?: read(ctx).also { book = it }

    private fun read(ctx: Context): ReviewBook {
        val f = file(ctx)
        if (!f.exists()) return move(ctx)
        return try {
            Reviews.parse(f.readText())
        } catch (e: Exception) {
            damaged = true
            ReviewBook()
        }
    }

    /** The first start after an update: the notes are still in links.json. */
    private fun move(ctx: Context): ReviewBook {
        val old = runCatching { Links.parseReviews(LinkStore.mineFile(ctx).readText()) }.getOrDefault(ReviewBook())
        if (old != ReviewBook()) writeSafely(file(ctx), Reviews.write(old))
        return old
    }

    /** What links.json on the phone must still keep, because it could not be written to reviews.json; normally nothing. */
    @Synchronized
    fun notMoved(ctx: Context): ReviewBook = book(ctx).let { if (file(ctx).exists()) ReviewBook() else it }

    /** Is there something to tell the user about a damaged file? True only once while the process is alive. */
    @Synchronized
    fun tellDamaged(ctx: Context): Boolean {
        book(ctx)
        return (damaged && !told).also { if (it) told = true }
    }

    /** False — the file could not be written; then nothing changes in memory either, as in [TagStore.change]. */
    @Synchronized
    private fun change(ctx: Context, edit: (ReviewBook) -> ReviewBook): Boolean {
        val old = book(ctx)
        val new = edit(old)
        if (new == old) return true
        if (!writeSafely(file(ctx), Reviews.write(new), damaged)) return false
        damaged = false
        book = new
        return true
    }

    /** Set the note of the app [pkg]; an empty one removes it. False — it could not be saved. */
    fun setNote(ctx: Context, pkg: String, note: String): Boolean =
        change(ctx) { Reviews.setNote(it, pkg, note, System.currentTimeMillis()) }.also { if (it) LinkStore.changed(ctx) }

    /** Set the rating of the app [pkg]; 0 removes it. False — it could not be saved. */
    fun setRate(ctx: Context, pkg: String, rate: Int): Boolean =
        change(ctx) { Reviews.setRate(it, pkg, rate, System.currentTimeMillis()) }.also { if (it) LinkStore.changed(ctx) }

    /** Mark the apps [pkgs] as favourites, or remove the mark, all in one step. False — it could not be saved. */
    fun setFavorite(ctx: Context, pkgs: Collection<String>, on: Boolean): Boolean =
        change(ctx) { Reviews.setFavorite(it, pkgs, on, System.currentTimeMillis()) }.also { if (it) LinkStore.changed(ctx) }

    /** Remove the notes, ratings and marks of the apps [pkgs], all in one step. False — it could not be saved. */
    fun clear(ctx: Context, pkgs: Collection<String>): Boolean =
        change(ctx) { Reviews.clear(it, pkgs, System.currentTimeMillis()) }.also { if (it) LinkStore.changed(ctx) }

    /** What an opened list or the server has: the newer entries win. False — they could not be saved. */
    fun import(ctx: Context, other: ReviewBook): Boolean = change(ctx) { Reviews.merge(it, other) }
}
