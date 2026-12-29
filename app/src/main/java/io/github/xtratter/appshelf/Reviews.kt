package io.github.xtratter.appshelf

import org.json.JSONObject

/** The user's own note about an app; empty — removed. */
data class NoteEntry(override val updated: Long, val note: String) : Entry

/** The user's rating of an app, 1 to [Reviews.MAX_RATE] stars; 0 — removed. */
data class RateEntry(override val updated: Long, val rate: Int) : Entry

/** Notes and ratings by package. They do not depend on each other: an app may have one of them, both or none. */
data class ReviewBook(val notes: Map<String, NoteEntry> = emptyMap(), val rates: Map<String, RateEntry> = emptyMap()) {
    fun note(pkg: String): String = notes[pkg]?.note.orEmpty()

    /** Stars of the app [pkg]; 0 — not rated. */
    fun rate(pkg: String): Int = rates[pkg]?.rate ?: 0

    /** For the filters: has the app [pkg] one of these [rates] (none — any) and, if [noted], a note? */
    fun matches(pkg: String, rates: Set<Int>, noted: Boolean): Boolean =
        (rates.isEmpty() || rate(pkg) in rates) && (!noted || note(pkg).isNotEmpty())

    /** For a saved list of the apps [pkgs]: it says what they have, but nothing about removed notes and ratings. */
    fun only(pkgs: Set<String>) = ReviewBook(notes.filter { (pkg, e) -> pkg in pkgs && e.note.isNotEmpty() },
        rates.filter { (pkg, e) -> pkg in pkgs && e.rate > 0 })
}

/** Changing and merging notes and ratings, and their form in files. No Android dependencies, covered by unit tests. */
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

    fun merge(a: ReviewBook, b: ReviewBook) = ReviewBook(Entry.merge(a.notes, b.notes), Entry.merge(a.rates, b.rates))

    // ---------- files ----------

    /** The rating as a text for people: «4 ⭐». */
    fun text(rate: Int): String = "$rate ⭐"

    /** A rating from a file; 0 — none, also for anything but a whole number from 1 to [MAX_RATE]. */
    fun parseRate(cell: String): Int = cell.trim().toIntOrNull()?.takeIf { it in 1..MAX_RATE } ?: 0

    /** Would the rating in this CSV [cell] still be there after reading and writing it? */
    fun keeps(cell: String): Boolean = cell.isBlank() || parseRate(cell) > 0

    /** Add the note and the rating of [pkg] to [o], its object in a JSON file; of a removed one there is only the date. */
    fun put(o: JSONObject, b: ReviewBook, pkg: String) {
        b.notes[pkg]?.let { if (it.note.isNotEmpty()) o.put("note", it.note); o.put("noteUpdated", it.updated) }
        b.rates[pkg]?.let { if (it.rate > 0) o.put("rate", it.rate); o.put("rateUpdated", it.updated) }
    }

    /** Read what [put] has written. Files of older versions have no «noteUpdated»: there the note is from [noted]. */
    fun read(apps: Map<String, JSONObject>, noted: (JSONObject) -> Long): ReviewBook {
        val notes = HashMap<String, NoteEntry>()
        val rates = HashMap<String, RateEntry>()
        for ((pkg, o) in apps) {
            val note = NoteEntry(if (o.has("noteUpdated")) o.optLong("noteUpdated") else noted(o), o.optString("note").ifBlank { "" })
            val rate = RateEntry(o.optLong("rateUpdated"), parseRate(o.optString("rate")))
            // without a value and a date the file says nothing about it
            if (note.note.isNotEmpty() || note.updated > 0) notes[pkg] = note
            if (rate.rate > 0 || rate.updated > 0) rates[pkg] = rate
        }
        return ReviewBook(notes, rates)
    }

    fun write(b: ReviewBook): String {
        val apps = JSONObject()
        for (pkg in (b.notes.keys + b.rates.keys).sorted()) apps.put(pkg, JSONObject().also { put(it, b, pkg) })
        return JSONObject().put("format", FORMAT).put("version", 1).put("apps", apps).toString(2) + "\n"
    }

    fun parse(text: String): ReviewBook {
        val o = JSONObject(text)
        require(o.optString("format") == FORMAT) { "not AppShelf reviews" }
        val apps = o.getJSONObject("apps")
        return read(apps.keys().asSequence().associateWith { apps.getJSONObject(it) }) { 0 }
    }
}
