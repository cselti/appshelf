package io.github.xtratter.appshelf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ForgetTest {
    private val chat = Tag("Chat", 1)
    private val work = Tag("Work", 2)
    private val tags = TagBook(listOf(chat, work), mapOf("tg" to TagEntry(10, listOf("Chat", "Work")), "zoom" to TagEntry(10, listOf("Work")), "here" to TagEntry(10, listOf("Chat"))))
    private val reviews = ReviewBook(mapOf("tg" to NoteEntry(10, "old account"), "here" to NoteEntry(10, "stays")), mapOf("tg" to RateEntry(10, 4), "zoom" to RateEntry(10, 1)),
        mapOf("zoom" to FavoriteEntry(10, true), "tg" to FavoriteEntry(5, false)))
    private val links = mapOf("tg" to LinkEntry(10, listOf(Link("https://a.example"), Link("https://b.example"))), "zoom" to LinkEntry(10, emptyList()), "here" to LinkEntry(10, listOf(Link("https://c.example"))))
    private val entries = mapOf("tg" to 6, "zoom" to 2, "here" to 9)

    private fun lost(scope: ForgetScope, vararg pkgs: String) = Forget.lost(pkgs.toList(), scope, entries, tags, reviews, links)

    @Test fun eachChoiceDeletesWhatItSays() {
        assertEquals(emptyMap<Kept, Int>(), lost(ForgetScope.LIST, "tg", "zoom"))
        assertEquals(mapOf(Kept.ENTRIES to 6), lost(ForgetScope.HISTORY, "tg"))
        assertEquals(mapOf(Kept.ENTRIES to 6, Kept.NOTES to 1, Kept.TAGS to 2, Kept.RATES to 1, Kept.LINKS to 2), lost(ForgetScope.ALL, "tg"))
        assertEquals(mapOf(Kept.ENTRIES to 8, Kept.NOTES to 1, Kept.TAGS to 3, Kept.RATES to 2, Kept.FAVORITES to 1, Kept.LINKS to 2), lost(ForgetScope.ALL, "tg", "zoom"))
        assertEquals("nothing is known", emptyMap<Kept, Int>(), lost(ForgetScope.ALL, "other"))
    }

    @Test fun otherPhonesLoseWhatIsInTheFileOnTheServer() {
        val onServer = Links.writeMine(links, reviews)
        assertEquals(setOf(Kept.NOTES, Kept.RATES, Kept.FAVORITES, Kept.LINKS), Kept.entries.filter { it.shared }.toSet())
        for (word in listOf("old account", "a.example", "\"favorite\": true", "\"rate\": 4")) assertTrue(word, word in onServer)
        assertTrue("tags are not in it", "Work" !in onServer)
    }

    @Test fun onlyTheForgottenAppsLoseEverything() {
        val gone = listOf("tg", "zoom", "other")
        val r = Reviews.clear(reviews, gone, 100)
        val t = Tags.clear(tags, gone, 100)
        val l = Links.clear(links, gone, 100)
        assertEquals(emptyMap<Kept, Int>(), Forget.lost(gone, ForgetScope.ALL, emptyMap(), t, r, l))
        assertEquals("stays", r.note("here")); assertEquals(listOf(chat), t.of("here")); assertEquals(links["here"], l["here"])
        assertEquals("the tags themselves stay", tags.tags, t.tags)
        assertEquals("what was not there leaves no entry", setOf("tg", "zoom", "here"), r.pkgs + t.apps.keys + l.keys)
        assertSame(reviews, Reviews.clear(reviews, listOf("other"), 100))
    }

    @Test fun anotherPhoneDoesNotBringAnythingBack() {
        val r = Reviews.clear(reviews, listOf("tg", "zoom"), 100)
        val l = Links.clear(links, listOf("tg", "zoom"), 100)
        val t = Tags.clear(tags, listOf("tg", "zoom"), 100)
        // the server and an older list have the old entries; the other phone gets the removal
        for (merged in listOf(Reviews.merge(r, reviews), Reviews.merge(reviews, r))) assertEquals(r, merged)
        for (merged in listOf(Entry.merge(l, links), Entry.merge(links, l))) assertEquals(l, merged)
        assertEquals(t.apps, Tags.load(t, tags.apps).apps)
        // through the file, as it is on the server
        val file = Links.writeMine(l, r)
        assertEquals("", Links.parseReviews(file).note("tg"))
        assertEquals(l["tg"], Links.parseMine(file)["tg"])
    }

    @Test fun aRemovalIsNewerEvenIfTheClockWentBack() {
        assertEquals(LinkEntry(11, emptyList()), Links.clear(links, listOf("tg"), 3)["tg"])
        assertEquals(NoteEntry(11, ""), Reviews.clear(reviews, listOf("tg"), 3).notes["tg"])
        assertEquals(TagEntry(11, emptyList()), Tags.clear(tags, listOf("tg"), 3).apps["tg"])
    }

    @Test fun tagsThatThisPhoneDoesNotKnowAreTakenOffToo() {
        val b = TagBook(listOf(chat), mapOf("tg" to TagEntry(10, listOf("Chat", "From a settings file"))))
        assertEquals(TagEntry(100, emptyList()), Tags.clear(b, listOf("tg"), 100).apps["tg"])
    }
}
