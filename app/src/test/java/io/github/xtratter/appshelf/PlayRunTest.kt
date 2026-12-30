package io.github.xtratter.appshelf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class PlayRunTest {
    /** A Google Play of our own: what it answers about each app, and what it was asked. */
    private inner class Play(val apps: Map<String, () -> ProtoMessage?>) {
        val asked = ArrayList<String>()
        val stored = LinkedHashMap<String, String>()
        var saves = 0
        var stop = false

        fun ask(vararg pkgs: String) = ask(pkgs.toList())
        fun ask(pkgs: List<String>) = PlayRun(
            details = { asked += it; (apps[it] ?: { null })() },
            keep = { stored += it; saves++ },
            stopped = { stop },
        ).run(pkgs)
    }

    /** Where Play has the category: 13.1.66.9.1.1 now. [moved] — a place that the app does not know yet. */
    private fun app(category: String?, moved: Boolean = false, type: String? = null): () -> ProtoMessage? = {
        val details = ProtoWriter().text(1, "Maker")
        if (type != null) details.text(18, type)
        if (category != null && !moved) details.message(66, ProtoWriter().message(9, ProtoWriter().message(1, ProtoWriter().text(1, category))))
        val doc = ProtoWriter().text(1, "p").message(13, ProtoWriter().message(1, details))
        if (category != null && moved) doc.message(70, ProtoWriter().text(4, category))
        ProtoMessage(ProtoWriter().message(2, ProtoWriter().message(4, doc)).bytes())
    }
    private fun fails(code: Int, message: String = "x"): () -> ProtoMessage? = { throw PlayException(message, code) }

    private val maps = PlayRun.CHECK to app("Travel & Local")
    private val movedMaps = PlayRun.CHECK to app("Travel & Local", moved = true)

    @Test fun oneOrTwoAppsAreAskedAboutLikeMany() {
        val play = Play(mapOf(maps, "bank" to app("Finance"), "shop" to app("Shopping")))
        play.ask("bank")
        assertEquals(mapOf("bank" to "FINANCE"), play.stored)
        play.ask("shop")
        assertEquals(mapOf("bank" to "FINANCE", "shop" to "SHOPPING"), play.stored)
        assertEquals("no check is needed when a category was read", listOf("bank", "shop"), play.asked)
    }

    @Test fun appsWithoutACategoryDoNotBlockTheOthers() {
        val play = Play(mapOf(maps, "a" to app(null), "b" to app(null), "c" to app(null), "d" to app("Tools")))
        play.ask("a", "b", "c", "d", "gone")
        assertEquals(mapOf("a" to "", "b" to "", "c" to "", "d" to "TOOLS", "gone" to ""), play.stored)
        assertEquals("the check is made once", 1, play.asked.count { it == PlayRun.CHECK })
    }

    @Test fun aRunOfAppsWithoutACategoryEndsWellAndIsNotRepeated() {
        val pkgs = (1..42).map { "app$it" }
        val play = Play(mapOf(maps) + pkgs.associateWith { app(null) })
        play.ask(pkgs)
        assertEquals(pkgs.associateWith { "" }, play.stored)
    }

    @Test fun nothingIsStoredAsTrueWhenGoogleHasMovedTheCategory() {
        // the new place is learned from the app that is known to have a category
        val play = Play(mapOf(movedMaps, "a" to app("Tools", moved = true), "b" to app(null), "c" to app("Puzzle", moved = true)))
        play.ask("a", "b", "c")
        assertEquals(mapOf("a" to "TOOLS", "b" to "", "c" to "GAME_PUZZLE"), play.stored)
        // it is nowhere: say so, and store nothing
        val none = Play(mapOf(PlayRun.CHECK to app(null), "a" to app(null), "b" to app(null)))
        val e = assertThrows(PlayException::class.java) { none.ask("a", "b") }
        assertEquals(PlayException.Kind.NO_CATEGORIES, e.kind)
        assertEquals(emptyMap<String, String>(), none.stored)
    }

    @Test fun aGameOrAnUnknownNameDoesNotProveThatCategoriesCanBeRead() {
        val play = Play(mapOf(movedMaps, "game" to app(null, type = "GAME"), "ads" to app("Contains ads"), "bank" to app("Finance", moved = true)))
        play.ask("game", "ads", "bank")
        assertEquals("FINANCE", play.stored["bank"])
        assertEquals("GAME", play.stored["game"])
    }

    @Test fun withoutTheCheckNothingUncertainIsStored() {
        // the app of the check is not to be had here
        val play = Play(mapOf("a" to app(null), "b" to app("Tools"), "c" to app(null)))
        play.ask("a", "b", "c")
        assertEquals("a is asked about again next time", mapOf("b" to "TOOLS", "c" to ""), play.stored)
    }

    @Test fun anAppThatPlayCannotAnswerAboutIsSkipped() {
        val play = Play(mapOf(maps, "a" to app("Tools"), "bad" to fails(500), "message" to fails(0, "Item not found"), "z" to app("Finance"),
            "empty" to { ProtoMessage(ProtoWriter().message(2, ProtoWriter()).bytes()) }))
        play.ask("a", "bad", "message", "z", "empty")
        assertEquals("the failed ones are left for another time", mapOf("a" to "TOOLS", "z" to "FINANCE"), play.stored)
        assertThrows("the only app failed", PlayException::class.java) { play.ask("bad") }
    }

    @Test fun severalFailuresInARowEndTheRunAndKeepWhatWasAnswered() {
        val play = Play(mapOf(maps, "a" to app("Tools"), "x" to fails(500), "y" to fails(500), "z" to fails(500), "b" to app("Finance")))
        assertThrows(PlayException::class.java) { play.ask("a", "x", "y", "z", "b") }
        assertEquals(mapOf("a" to "TOOLS"), play.stored)
        assertFalse("b" in play.asked)
    }

    @Test fun troubleWithTheAccountTheLimitOrTheNetworkEndsTheRunAtOnce() {
        val network = IOException("reset")
        for (trouble in listOf(fails(401), fails(429), fails(503), { throw network }, { throw TokenMissing() })) {
            val play = Play(mapOf(maps, "a" to app("Tools"), "x" to trouble, "b" to app("Finance")))
            assertThrows(IOException::class.java) { play.ask("a", "x", "b") }
            assertEquals("what was answered is kept", mapOf("a" to "TOOLS"), play.stored)
            assertFalse("b" in play.asked)
        }
    }

    @Test fun stopKeepsEveryAnswer() {
        val pkgs = (1..19).map { "app$it" }
        val apps = HashMap<String, () -> ProtoMessage?>(pkgs.associateWith { app("Tools") })
        val play = Play(apps)
        apps["app18"] = { play.stop = true; app("Tools")() }
        assertThrows(PlayStopped::class.java) { play.ask(pkgs) }
        assertEquals(pkgs.take(18), play.stored.keys.toList())
        assertEquals("saved in groups of ten and at the end", 2, play.saves)
    }

    @Test fun afterAStopNothingIsAskedAtAll() {
        val play = Play(mapOf("a" to app("Tools"))).apply { stop = true }
        assertThrows(PlayStopped::class.java) { play.ask("a") }
        assertTrue(play.asked.isEmpty())
        assertEquals(0, play.saves)
    }

    @Test fun answersThatCannotBeSavedEndTheRun() {
        val full = IOException("full")
        val run = PlayRun(details = { app("Tools")() }, keep = { throw full })
        assertSame(full, assertThrows(IOException::class.java) { run.run(listOf("a")) })
    }
}
