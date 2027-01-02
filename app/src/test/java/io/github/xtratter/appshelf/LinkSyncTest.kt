package io.github.xtratter.appshelf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Several phones that share links, notes, ratings and favourites through the links.json of a server and of folders. */
class LinkSyncTest {
    private val now = 1_800_000_000_000
    private val link = Link("https://a.example")

    /** A links.json in memory; with [down] it cannot be read, but could still be overwritten, with [readOnly] not written. */
    private class File(var text: String = "", val conflicts: MutableList<String> = ArrayList()) : SharedLinks {
        var writes = 0; var down: IOException? = null; var readOnly: IOException? = null; var onWrite: () -> Unit = {}
        /** What another phone does after this one has read, and the text that was read. */
        var between: () -> Unit = {}; private var read = ""
        override fun links(): String { down?.let { throw it }; return text.also { read = it; between() } }
        override fun saveLinks(text: String) { readOnly?.let { throw it }; if (this.text != read) throw Changed(); this.text = text; writes++; onWrite() }
        override fun linksConflicts(): List<String> = conflicts
        fun book() = Links.parseReviews(text)
    }

    /** A phone that shares through [files]; with [full] storage it cannot save anything. */
    private class Phone(vararg val files: File) : LinkSync.Phone {
        var links = emptyMap<String, LinkEntry>(); var book = ReviewBook(); var full = false
        override fun links() = links
        override fun reviews() = book
        override fun import(links: Map<String, LinkEntry>, reviews: ReviewBook): Boolean {
            if (full) return false
            this.links = Entry.merge(this.links, links); book = Reviews.merge(book, reviews)
            return true
        }
        fun sync() = LinkSync.run(this, files.toList())
        /** The same steps as MainActivity.showSnapshot. */
        fun open(s: Snapshot, now: Long) = import(Links.opened(s.links, links, now), Reviews.opened(s.reviews, book, now))
        fun note(pkg: String, text: String, at: Long) { book = Reviews.setNote(book, pkg, text, at) }
    }

    private fun LinkSync.State?.isShared() = this == LinkSync.State.Shared
    private fun sheet(link: String, note: String, rate: String) = ListFile.read("package,links,note,rate\r\nx,$link,$note,$rate\r\ny,,,\r\n")
    private fun values(p: Phone) = listOf(p.links["x"]?.links?.singleOrNull()?.url.orEmpty(), p.book.note("x"), p.book.rate("x"))

    // ---------- the normal case ----------

    @Test fun nothingIsWrittenWithoutAReason() {
        val server = File(); val phone = Phone(server)
        val empty = phone.sync()
        assertTrue(empty.states[server].isShared()); assertFalse(empty.changed)
        assertEquals("there is nothing to share yet", 0, server.writes)
        phone.links = mapOf("x" to LinkEntry(now, listOf(link))); phone.note("x", "mine", now)
        val first = phone.sync()
        assertFalse("the phone has nothing new", first.changed)
        repeat(3) { phone.sync() }
        assertEquals("written once", 1, server.writes)
        assertEquals(phone.links, Links.parseMine(server.text)); assertEquals(phone.book, server.book())
    }

    @Test fun whatOnePlaceBringsGetsToTheOthersAtOnce() {
        val server = File(); val folder = File()
        Phone(server).apply { note("x", "over the server", now) }.sync()
        Phone(folder).apply { note("y", "over the folder", now) }.sync()
        val both = Phone(server, folder).apply { note("z", "its own", now) }
        assertTrue(both.sync().changed)
        for (b in listOf(both.book, server.book(), folder.book()))
            assertEquals(listOf("over the server", "over the folder", "its own"), listOf("x", "y", "z").map(b::note))
        assertFalse("the second time nothing is new", both.sync().changed)
        assertEquals(2, server.writes); assertEquals(2, folder.writes)
    }

    @Test fun theNewerChangeWinsAndWhatWasRemovedStaysAway() {
        val server = File(); val a = Phone(server); val b = Phone(server)
        a.note("x", "first", now); a.sync(); b.sync()
        b.note("x", "second", now + 1); b.sync(); a.sync()
        assertEquals("second", a.book.note("x"))
        a.note("x", "", now + 2); a.links = mapOf("x" to LinkEntry(now + 2, emptyList())); a.sync()
        b.sync(); b.sync(); a.sync()
        for (r in listOf(a.book, b.book, server.book())) assertEquals("", r.note("x"))
    }

    // ---------- what can go wrong ----------

    @Test fun aPlaceThatCannotBeReadIsNotWrittenAndTheOthersGoOn() {
        val server = File("old").apply { down = IOException("no network") }; val folder = File()
        val phone = Phone(server, folder).apply { note("x", "mine", now) }
        val r = phone.sync()
        assertSame(server.down, (r.states[server] as LinkSync.State.Failed).e)
        assertTrue(r.states[folder].isShared()); assertEquals("mine", folder.book().note("x"))
        assertEquals("old", server.text); assertEquals(0, server.writes)
        server.down = null; server.text = ""
        assertTrue("the next time it gets all", phone.sync().states[server].isShared())
        assertEquals("mine", server.book().note("x"))
    }

    @Test fun aDamagedOrForeignFileIsNeverOverwritten() {
        val good = File(); Phone(good).apply { note("old", "of a phone that is no longer used", now) }.sync()
        for (text in listOf("""[{"title": "bookmarks of another program"}]""", """{"bookmarks": []}""", good.text.dropLast(40),
            """{"format": "AppShelf-links", "apps": {"x": {"note": "fine"}, "y": "broken"}}""")) {
            val bad = File(text); val other = File()
            val phone = Phone(bad, other).apply { note("x", "mine", now) }
            val r = phone.sync()
            assertEquals(LinkSync.State.Damaged, r.states[bad])
            assertEquals(text, bad.text); assertEquals(0, bad.writes)
            assertTrue(r.states[other].isShared()); assertEquals("mine", other.book().note("x"))
        }
        // only an empty one counts as none: a write that failed has left it, or another phone is just making it
        val empty = File(" \n"); Phone(empty).apply { note("x", "mine", now) }.sync()
        assertEquals("mine", empty.book().note("x"))
    }

    @Test fun aWriteThatFailsIsToldAndMadeUpFor() {
        val server = File().apply { readOnly = IOException("no space on the server") }; val folder = File()
        val phone = Phone(server, folder).apply { note("x", "mine", now) }
        val r = phone.sync()
        assertSame(server.readOnly, (r.states[server] as LinkSync.State.Failed).e); assertTrue(r.states[folder].isShared())
        server.readOnly = null
        assertTrue(phone.sync().states[server].isShared()); assertEquals("mine", server.book().note("x"))
        assertEquals("the folder had it already", 1, folder.writes)
    }

    @Test fun whatAnotherPhoneWritesMeanwhileIsNotLost() {
        val server = File(); val folder = File()
        val b = Phone(server).apply { note("y", "of the other phone", now) }
        server.between = { server.between = {}; b.sync() }
        val a = Phone(server, folder).apply { note("x", "mine", now) }
        val r = a.sync()
        assertTrue(r.states[server].isShared()); assertTrue(r.changed)
        for (book in listOf(a.book, server.book(), folder.book())) assertEquals(listOf("mine", "of the other phone"), listOf("x", "y").map(book::note))

        // one that writes all the time: not for ever, and nothing of it is overwritten
        var n = 0
        server.between = { server.text = Links.writeMine(emptyMap(), Reviews.setNote(ReviewBook(), "z", "no. ${++n}", now + n)) }
        a.note("x", "again", now + 9)
        val busy = a.sync()
        assertTrue((busy.states[server] as LinkSync.State.Failed).e is Changed)
        assertEquals(3, n); assertEquals("no. 3", server.book().note("z"))
        assertTrue("the folder does not wait for it", busy.states[folder].isShared())
    }

    @Test fun aPhoneThatCannotSaveTakesNothingAway() {
        val server = File(); Phone(server).apply { note("x", "theirs", now) }.sync()
        val before = server.text; val folder = File()
        val phone = Phone(server, folder).apply { note("y", "mine", now); full = true }
        val r = phone.sync()
        assertEquals("nothing is known to be shared", emptyMap<File, LinkSync.State>(), r.states)
        assertEquals(before, server.text); assertEquals(0, folder.writes)
    }

    @Test fun conflictCopiesAreMergedButNeverBeatLinksJson() {
        val old = File(); Phone(old).apply { note("x", "older", now); note("y", "only in the copy", now); note("same", "copy", now) }.sync()
        val folder = File(conflicts = mutableListOf("damaged {", old.text))
        Phone(folder).apply { note("x", "newer", now + 1); note("same", "links.json", now) }.let { folder.text = Links.writeMine(it.links, it.book) }
        val phone = Phone(folder)
        assertTrue(phone.sync().states[folder].isShared())
        for (b in listOf(phone.book, folder.book()))
            assertEquals(listOf("newer", "only in the copy", "links.json"), listOf("x", "y", "same").map(b::note))
        phone.note("y", "", now + 5); phone.sync(); phone.sync()
        assertEquals("the copy is still there, but does not bring back what was removed", "", phone.book.note("y"))
        assertEquals(2, folder.writes)
    }

    // ---------- entries without a date, from a CSV ----------

    @Test fun theCsvOpenedLastWinsOnAllPhones() {
        val server = File(); val a = Phone(server); val b = Phone(server)
        a.open(sheet("https://a.example", "first", "3"), now); a.sync(); b.sync()
        b.open(sheet("https://b.example", "second", "5"), now + 5000); b.sync(); a.sync()
        for (p in listOf(a, b)) assertEquals(listOf<Any>("https://b.example", "second", 5), values(p))
        val writes = server.writes
        repeat(3) { a.sync(); b.sync() }
        assertEquals("nothing is sent again and again", writes, server.writes)
        // what was set by hand on a phone is newer than any CSV, whenever that is opened
        b.book = Reviews.setRate(b.book, "x", 1, now + 6000); b.sync()
        a.open(sheet("https://c.example", "third", "4"), now + 60_000); a.sync(); b.sync()
        for (p in listOf(a, b)) assertEquals(listOf<Any>("https://c.example", "third", 1), values(p))
        // two lists in the same second, or after the clock was moved back: the later one counts
        a.open(sheet("https://d.example", "fourth", ""), now + 60_000); a.open(sheet("https://e.example", "fifth", ""), now); a.sync(); b.sync()
        assertEquals(listOf<Any>("https://e.example", "fifth", 1), values(b))
    }

    @Test fun anOlderCopyInTheFolderDoesNotUndoANewerCsv() {
        val server = File(); val folderA = File(); val folderB = File()
        val a = Phone(server, folderA); val b = Phone(server, folderB); val c = Phone(server)
        fun all() { for (p in listOf(a, b, c)) p.sync() }
        a.open(sheet("https://a.example", "first", "3"), now); all(); all()
        c.open(sheet("https://b.example", "second", "5"), now + 5000); c.sync(); all(); all()
        for (p in listOf(a, b, c)) assertEquals(listOf<Any>("https://b.example", "second", 5), values(p))
        val writes = listOf(server, folderA, folderB).map { it.writes }
        repeat(3) { all() }
        assertEquals("they agree and stop writing", writes, listOf(server, folderA, folderB).map { it.writes })
    }

    // ---------- when the server is asked ----------

    @Test fun theServerLacksWhatCameFromTheFolderOrWasChangedMeanwhile() {
        val server = File(); val folder = File(); Phone(folder).apply { note("x", "over the folder", now) }.sync()
        val phone = Phone(folder)
        assertEquals("the folder alone", true, LinkSync.dirty(phone.sync(), done = false))
        assertNull("nothing new: as before", LinkSync.dirty(phone.sync(), done = false))
        val both = Phone(server, folder).apply { book = phone.book }
        assertEquals(false, LinkSync.dirty(both.sync(), done = true))
        both.note("y", "first", now + 1)
        server.onWrite = { both.note("y", "typed while it was sent", now + 2); server.onWrite = {} }
        val r = both.sync()
        assertTrue(r.pending); assertNull("still to be sent", LinkSync.dirty(r, done = true))
        both.sync(); assertEquals("typed while it was sent", server.book().note("y"))
    }

    @Test fun aPlaceThatCostsNetworkIsAskedOnlyIfThereIsAReason() {
        val hour = 60 * 60 * 1000L
        fun due(force: Boolean = false, dirty: Boolean = false, damaged: Boolean = false, ago: Long = hour) = LinkSync.due(force, dirty, damaged, now - ago, now)
        assertFalse(due()); assertFalse(due(ago = 6 * hour)); assertTrue(due(ago = 6 * hour + 1))
        assertTrue(due(force = true)); assertTrue(due(dirty = true)); assertTrue("it may have been put right", due(damaged = true))
        assertTrue("never yet", LinkSync.due(false, false, false, 0, now))
    }
}
