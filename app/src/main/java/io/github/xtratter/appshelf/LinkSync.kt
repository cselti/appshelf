package io.github.xtratter.appshelf

import java.io.IOException

/** Another phone has written the links.json since it was read, so it was not overwritten. */
internal class Changed : IOException("changed meanwhile")

/** A links.json that several phones share, in a [Place]. */
internal interface SharedLinks {
    /** The shared links.json; empty — there is none yet. If that is not known, it throws: nothing may be written then. */
    fun links(): String
    /** Write links.json; throws [Changed] if it is not the one that [links] has read last, as far as that can be found out. */
    fun saveLinks(text: String)
    /** Copies of links.json that a sync app has put aside because there were two versions: what only they have would be lost. */
    fun linksConflicts(): List<String> = emptyList()
}

/** The file [name] on the WebDAV server. */
internal class ServerLinks(private val dav: () -> WebDav, private val name: String) : SharedLinks {
    /** What was read last: whether the file was there, its text and its ETag. */
    private data class Read(val there: Boolean, val text: String, val tag: String?)
    private var read: Read? = null
    /** The server did not let us replace this. If it is still the same then, the server does not understand the condition. */
    private var refused: Read? = null

    override fun links(): String {
        val r = try {
            dav().getTagged(name).let { (body, tag) -> Read(true, body.toString(Charsets.UTF_8), tag) }
        } catch (e: WebDav.HttpError) {
            if (e.code == 404) Read(false, "", null) else throw e
        }
        read = r
        return r.text
    }

    override fun saveLinks(text: String) {
        val r = read
        val condition = when {
            r == null || r == refused -> emptyMap()
            !r.there -> mapOf("If-None-Match" to "*")
            // a weak one («W/…») never matches here
            r.tag?.startsWith("\"") == true -> mapOf("If-Match" to r.tag)
            else -> emptyMap()
        }
        try {
            dav().put(name, text.toByteArray(), Format.JSON.mime, condition)
        } catch (e: WebDav.HttpError) {
            if (e.code != 412) throw e
            refused = r
            throw Changed()
        }
    }
}

/**
 * The sync of links, notes, ratings and favourites with the links.json in several places, see [LinkStore.sync]. No Android dependencies,
 * covered by unit tests.
 */
internal object LinkSync {
    private const val EVERY = 6 * 60 * 60 * 1000L

    /** What this phone has. */
    interface Phone {
        fun links(): Map<String, LinkEntry>
        fun reviews(): ReviewBook
        /** Merge these into what the phone has, the newer entries win; false — they could not be saved. */
        fun import(links: Map<String, LinkEntry>, reviews: ReviewBook): Boolean
    }

    /** How it went with a place. */
    sealed interface State {
        /** It has the same as this phone now. */
        data object Shared : State
        /** Its links.json is damaged or from another program. It is left alone: it may be the only copy of something. */
        data object Damaged : State
        /** It could not be read or written. */
        class Failed(val e: Throwable) : State
    }

    /**
     * [states] — of the places; one is missing if it was read but the phone could not save what it has. [changed] — the phone has something new.
     * [pending] — something was changed on the phone while the places were written, and they do not have it yet.
     */
    class Result<P>(val states: Map<P, State>, val changed: Boolean, val pending: Boolean)

    private fun Phone.have() = links() to reviews()

    /** Merge what the [phone] and all [places] have, and write the result to both sides. If another phone has written meanwhile, all is done again. */
    fun <P : SharedLinks> run(phone: Phone, places: List<P>): Result<P> {
        val before = phone.have()
        for (attempt in 1..3) {
            val (states, mine) = once(phone, places)
            if (attempt < 3 && states.values.any { it is State.Failed && it.e is Changed }) continue
            return Result(states, changed = before != mine, pending = phone.have() != mine)
        }
        error("not reached")
    }

    /** One pass; also returns what the phone had when the places were written. */
    private fun <P : SharedLinks> once(phone: Phone, places: List<P>): Pair<Map<P, State>, Pair<Map<String, LinkEntry>, ReviewBook>> {
        val states = LinkedHashMap<P, State>()
        // everything is read first, so that what one place brings gets to the others at once
        val found = places.mapNotNull { place ->
            val text = runCatching { place.links() }.getOrElse { states[place] = State.Failed(it); return@mapNotNull null }
            val theirs = parse(text)
            if (theirs == null) states[place] = State.Damaged
            theirs?.let { place to it }
        }
        // first what a sync app has put aside, so that links.json wins where the dates are equal
        val aside = found.flatMap { (place, _) -> runCatching { place.linksConflicts() }.getOrDefault(emptyList()) }.mapNotNull(::parse)
        val saved = (aside + found.map { it.second }).all { (links, reviews) -> phone.import(links, reviews) }
        val mine = phone.have()
        // not saved here (the storage is full): then they must not disappear from the places either
        if (saved) for ((place, theirs) in found) {
            val r = runCatching { if (theirs != mine) place.saveLinks(Links.writeMine(mine.first, mine.second)) }
            states[place] = r.exceptionOrNull()?.let { State.Failed(it) } ?: State.Shared
        }
        return states to mine
    }

    /** What a links.json says; empty for an empty one, null — it is not one of AppShelf, or damaged. */
    private fun parse(text: String): Pair<Map<String, LinkEntry>, ReviewBook>? = runCatching { Links.parseMine(text) to Links.parseReviews(text) }.getOrNull()

    /** Does the phone have something that a place lacks, after a sync with the result [r]? [done] — it was shared with this place; null — as before. */
    fun dirty(r: Result<*>, done: Boolean): Boolean? = when {
        done -> if (r.pending) null else false
        r.changed -> true   // from another place
        else -> null
    }

    /** Is a place that costs network to be asked now? If there is something to send ([dirty]), its file was [damaged], the last time was long ago ([synced]), or if [force]. */
    fun due(force: Boolean, dirty: Boolean, damaged: Boolean, synced: Long, now: Long): Boolean = force || dirty || damaged || now - synced > EVERY
}
