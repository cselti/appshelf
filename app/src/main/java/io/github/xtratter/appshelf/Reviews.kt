package io.github.xtratter.appshelf

import org.json.JSONObject

/** The user's own note about an app; empty — removed. */
data class NoteEntry(override val updated: Long, val note: String) : Entry

/** The user's rating of an app, 1 to [Reviews.MAX_RATE] stars; 0 — removed. */
data class RateEntry(override val updated: Long, val rate: Int) : Entry

/** The user's mark «favourite»; false — removed. */
data class FavoriteEntry(override val updated: Long, val favorite: Boolean) : Entry

/** Notes, ratings and favourites by package. They do not depend on each other: an app may have any of them, all or none. */
data class ReviewBook(val notes: Map<String, NoteEntry> = emptyMap(), val rates: Map<String, RateEntry> = emptyMap(),
                      val favorites: Map<String, FavoriteEntry> = emptyMap()) {
    /** All apps that the book says something about, also that something was removed. */
    val pkgs: Set<String> get() = notes.keys + rates.keys + favorites.keys

    fun note(pkg: String): String = notes[pkg]?.note.orEmpty()

    /** Stars of the app [pkg]; 0 — not rated. */
    fun rate(pkg: String): Int = rates[pkg]?.rate ?: 0

    fun favorite(pkg: String): Boolean = favorites[pkg]?.favorite ?: false

    /** For the filters: has the app [pkg] one of these [rates] (none — any) and, if [noted], a note, and is it, if [loved], a favourite? */
    fun matches(pkg: String, rates: Set<Int>, noted: Boolean, loved: Boolean = false): Boolean =
        (rates.isEmpty() || rate(pkg) in rates) && (!noted || note(pkg).isNotEmpty()) && (!loved || favorite(pkg))

    /** For a saved list of the apps [pkgs]: it says what they have, but nothing about what was removed. */
    fun only(pkgs: Set<String>) = ReviewBook(notes.filter { (pkg, e) -> pkg in pkgs && e.note.isNotEmpty() },
        rates.filter { (pkg, e) -> pkg in pkgs && e.rate > 0 }, favorites.filter { (pkg, e) -> pkg in pkgs && e.favorite })

}

/** Changing and merging notes, ratings and favourites, and their form in files. No Android dependencies, covered by unit tests. */
object Reviews {
    private const val FORMAT = "AppShelf-reviews"
    const val MAX_RATE = 5

    /** The book with another [note] of the app [pkg], empty — without it; if nothing changes, the entry keeps its date. */
    fun setNote(b: ReviewBook, pkg: String, note: String, now: Long): ReviewBook = note.trim().let { n ->
        if (n == b.note(pkg)) b else b.copy(notes = b.notes + (pkg to NoteEntry(Entry.next(b.notes[pkg], now), n)))
    }

    /** The same for the [rate]; 0 — without it. */
    fun setRate(b: ReviewBook, pkg: String, rate: Int, now: Long): ReviewBook =
        if (rate == b.rate(pkg)) b else b.copy(rates = b.rates + (pkg to RateEntry(Entry.next(b.rates[pkg], now), rate)))

    /** The apps [pkgs] are favourites from now on, or not any more; those where nothing changes keep their date. */
    fun setFavorite(b: ReviewBook, pkgs: Collection<String>, on: Boolean, now: Long): ReviewBook = pkgs.filter { b.favorite(it) != on }.let { changed ->
        if (changed.isEmpty()) b else b.copy(favorites = b.favorites + changed.map { it to FavoriteEntry(Entry.next(b.favorites[it], now), on) })
    }

    /** The apps [pkgs] without note, rating and mark. As after removing each by hand, their dates stay, so that no other phone brings them back. */
    fun clear(b: ReviewBook, pkgs: Collection<String>, now: Long): ReviewBook =
        pkgs.fold(setFavorite(b, pkgs, false, now)) { book, pkg -> setRate(setNote(book, pkg, "", now), pkg, 0, now) }

    fun merge(a: ReviewBook, b: ReviewBook) =
        ReviewBook(Entry.merge(a.notes, b.notes), Entry.merge(a.rates, b.rates), Entry.merge(a.favorites, b.favorites))

    /** What the list opened [now] has ([b]), entries without a date with one: see [Entry.opened]. [mine] is the book of this phone. */
    fun opened(b: ReviewBook, mine: ReviewBook, now: Long) = ReviewBook(
        b.notes.mapValues { (pkg, e) -> if (e.updated > 0) e else e.copy(updated = Entry.opened(mine.notes[pkg], now)) },
        b.rates.mapValues { (pkg, e) -> if (e.updated > 0) e else e.copy(updated = Entry.opened(mine.rates[pkg], now)) },
        b.favorites.mapValues { (pkg, e) -> if (e.updated > 0) e else e.copy(updated = Entry.opened(mine.favorites[pkg], now)) })

    // ---------- files ----------

    /** The rating as a text for people: «4 ⭐». */
    fun text(rate: Int): String = "$rate ⭐"

    /** A rating from a file; 0 — none, also for anything but a whole number from 1 to [MAX_RATE]. */
    fun parseRate(cell: String): Int = cell.trim().toIntOrNull()?.takeIf { it in 1..MAX_RATE } ?: 0

    /** Would the rating in this CSV [cell] still be there after reading and writing it? */
    fun keeps(cell: String): Boolean = cell.isBlank() || parseRate(cell) > 0

    /** The mark of a favourite before the name of an app in a text for people. */
    const val HEART = "❤️ "

    /** Is the app a favourite, by this CSV [cell]? A spreadsheet may turn «true» into «TRUE». */
    fun parseFavorite(cell: String): Boolean = cell.trim().equals("true", ignoreCase = true)

    /** Would this CSV [cell] still mean the same after reading and writing it? */
    fun keepsFavorite(cell: String): Boolean = cell.isBlank() || parseFavorite(cell) || cell.trim().equals("false", ignoreCase = true)

    /** Add what the book has about [pkg] to [o], its object in a JSON file; of what was removed there is only the date. */
    fun put(o: JSONObject, b: ReviewBook, pkg: String) {
        b.notes[pkg]?.let { if (it.note.isNotEmpty()) o.put("note", it.note); o.put("noteUpdated", it.updated) }
        b.rates[pkg]?.let { if (it.rate > 0) o.put("rate", it.rate); o.put("rateUpdated", it.updated) }
        b.favorites[pkg]?.let { if (it.favorite) o.put("favorite", true); o.put("favoriteUpdated", it.updated) }
    }

    /** Read what [put] has written. Files of older versions have no «noteUpdated»: there the note is from [noted]. */
    fun read(apps: Map<String, JSONObject>, noted: (JSONObject) -> Long): ReviewBook {
        val notes = HashMap<String, NoteEntry>()
        val rates = HashMap<String, RateEntry>()
        val favorites = HashMap<String, FavoriteEntry>()
        for ((pkg, o) in apps) {
            val note = NoteEntry(if (o.has("noteUpdated")) o.optLong("noteUpdated") else noted(o), o.optString("note").ifBlank { "" })
            val rate = RateEntry(o.optLong("rateUpdated"), parseRate(o.optString("rate")))
            val favorite = FavoriteEntry(o.optLong("favoriteUpdated"), o.optBoolean("favorite"))
            // without a value and a date the file says nothing about it
            if (note.note.isNotEmpty() || note.updated > 0) notes[pkg] = note
            if (rate.rate > 0 || rate.updated > 0) rates[pkg] = rate
            if (favorite.favorite || favorite.updated > 0) favorites[pkg] = favorite
        }
        return ReviewBook(notes, rates, favorites)
    }

    fun write(b: ReviewBook): String {
        val apps = JSONObject()
        for (pkg in b.pkgs.sorted()) apps.put(pkg, JSONObject().also { put(it, b, pkg) })
        return JSONObject().put("format", FORMAT).put("version", 1).put("apps", apps).toString(2) + "\n"
    }

    fun parse(text: String): ReviewBook {
        val o = JSONObject(text)
        require(o.optString("format") == FORMAT) { "not AppShelf reviews" }
        val apps = o.getJSONObject("apps")
        return read(apps.keys().asSequence().associateWith { apps.getJSONObject(it) }) { 0 }
    }
}
