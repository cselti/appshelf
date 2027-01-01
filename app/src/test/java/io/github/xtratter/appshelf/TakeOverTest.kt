package io.github.xtratter.appshelf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When to ask before an opened list changes the notes, ratings, favourites, links and tags of this phone. */
class TakeOverTest {
    private val link = Link("https://a.example")

    @Test fun onlyTheListOfAnotherPhoneIsAskedAbout() {
        val me = "Anna (Pixel 8) · Android 16"
        assertTrue(TakeOver.ofOther("Ben (Pixel 8) · Android 16", me))
        assertFalse(TakeOver.ofOther(me, me))
        assertFalse("before an update of Android", TakeOver.ofOther("Anna (Pixel 8) · Android 15", me))
        assertFalse("a CSV does not say it", TakeOver.ofOther("", me))
    }

    @Test fun aNewPhoneHasNothingToLose() {
        assertFalse(TakeOver.hasOwn(emptyMap(), ReviewBook(), TagBook()))
        assertFalse("only what was removed", TakeOver.hasOwn(mapOf("x" to LinkEntry(1, emptyList())), ReviewBook(rates = mapOf("x" to RateEntry(1, 0))), TagBook(apps = mapOf("x" to TagEntry(1, emptyList())))))
        assertTrue(TakeOver.hasOwn(mapOf("x" to LinkEntry(1, listOf(link))), ReviewBook(), TagBook()))
        assertTrue(TakeOver.hasOwn(emptyMap(), ReviewBook(favorites = mapOf("x" to FavoriteEntry(1, true))), TagBook()))
        assertTrue(TakeOver.hasOwn(emptyMap(), ReviewBook(), TagBook(apps = mapOf("x" to TagEntry(1, listOf("Games"))))))
    }

    @Test fun onlyAppsThatWouldChangeCount() {
        val mine = ReviewBook(mapOf("note" to NoteEntry(10, "mine"), "newer" to NoteEntry(90, "mine"), "same" to NoteEntry(10, "same")))
        val tags = TagBook(apps = mapOf("tag" to TagEntry(10, listOf("Work")), "case" to TagEntry(10, listOf("Work"))))
        val s = Snapshot(1, "Ben", emptyList(), links = mapOf("link" to LinkEntry(50, listOf(link))),
            tags = mapOf("tag" to TagEntry(50, listOf("Games")), "case" to TagEntry(50, listOf("work"))),
            reviews = ReviewBook(mapOf("note" to NoteEntry(50, "his"), "newer" to NoteEntry(50, "his"), "same" to NoteEntry(50, "same")),
                mapOf("rate" to RateEntry(50, 4)), mapOf("heart" to FavoriteEntry(50, true))))
        assertEquals(setOf("link", "note", "tag", "rate", "heart"), TakeOver.affected(s, emptyMap(), mine, tags))
        assertEquals(emptySet<String>(), TakeOver.affected(Snapshot(1, "Ben", emptyList()), emptyMap(), mine, tags))
    }
}
