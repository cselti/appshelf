package io.github.xtratter.appshelf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListEditTest {
    private fun app(pkg: String, version: String = "1", system: Boolean = false) =
        AppInfo(pkg, pkg, versionName = version, installer = "com.android.vending", system = system)
    private fun entry(updated: Long, url: String) = LinkEntry(updated, listOf(Link(url)))
    private fun Snapshot.pkgs() = apps.map { it.pkg }

    private val saved = Snapshot(1_760_000_000_000, "POCO F3 · Android 16", listOf(app("a"), app("c")),
        mapOf("a" to entry(10, "https://a.example/old"), "c" to entry(10, "https://c.example")))

    @Test fun addsAForgottenAppAndKeepsTheRest() {
        val s = ListEdit.apply(saved, listOf(app("a"), app("b"), app("x")), setOf("x"), emptyMap())
        assertEquals(listOf("a", "b", "c"), s.pkgs())   // "c" is not installed but stays
        assertEquals(saved.created, s.created)
        assertEquals(saved.device, s.device)
        assertEquals(saved.links, s.links)
    }

    @Test fun removesAppsWithTheirLinks() {
        val s = ListEdit.apply(saved, emptyList(), setOf("c"), mapOf("c" to entry(99, "https://c.example/new")))
        assertEquals(listOf("a"), s.pkgs())
        assertEquals(setOf("a"), s.links.keys)
    }

    @Test fun savedEntryWinsOverInstalledOne() {
        val list = ListEdit.candidates(saved.apps, listOf(app("a", "2"), app("b", "2")))
        assertEquals(listOf("1", "2", "1"), list.map { it.versionName })
        assertEquals("1", ListEdit.apply(saved, listOf(app("a", "2")), emptySet(), emptyMap()).apps[0].versionName)
    }

    /** The caller passes only visible installed apps; a hidden entry of the list is never in the excluded set. */
    @Test fun hiddenSystemAppsOfTheListStay() {
        val s = saved.copy(apps = saved.apps + app("sys", system = true))
        assertEquals(listOf("a", "b", "sys"), ListEdit.apply(s, listOf(app("b")), setOf("c"), emptyMap()).pkgs())
    }

    @Test fun takesNewerOwnLinksAndNotesOnlyForAppsInTheList() {
        val mine = mapOf("a" to entry(20, "https://a.example/new"), "c" to entry(1, "https://c.example/stale"), "z" to entry(50, "https://z.example"))
        val s = ListEdit.apply(saved, listOf(app("b")), emptySet(), mine, myReviews = ReviewBook(mapOf("b" to NoteEntry(5, "note"), "z" to NoteEntry(5, "z"))))
        assertEquals(setOf("a", "c"), s.links.keys)
        assertEquals("https://a.example/new", s.links.getValue("a").links[0].url)
        assertEquals("https://c.example", s.links.getValue("c").links[0].url)
        assertEquals(mapOf("b" to NoteEntry(5, "note")), s.reviews.notes)
    }

    @Test fun editedListSurvivesJson() {
        // an installed app has a category and a size, which are not in the file: after a rotation the list must still be the one that was saved
        val s = ListEdit.apply(saved, listOf(app("b").copy(category = Category.GAMES, size = 5)), setOf("c"), emptyMap())
        assertTrue(s.apps.any { it.pkg == "b" })
        assertEquals(s, ListFile.read(ListFile.write(s, Format.JSON)))
    }

    @Test fun originRoundTrip() {
        for (o in listOf(ListOrigin.File("content://x/1", "my, list.json", Format.JSON), ListOrigin.File("content://x/2", "f.csv", null),
            ListOrigin.Server("POCO F3/AppShelf.json", Format.JSON), ListOrigin.Server("AppShelf.csv", null)))
            assertEquals(o, ListOrigin.decode(o.encode()))
        assertNull(ListOrigin.decode(null))
        assertNull(ListOrigin.decode(listOf("other", "", "x")))
    }

    @Test fun copyNames() {
        assertEquals("AppShelf-2026-11-13-edited.json", ListEdit.copyName(ListOrigin.File("u", "AppShelf-2026-11-13.csv", Format.CSV)))
        assertEquals("old-edited.json", ListEdit.copyName(ListOrigin.Server("Phone/old-edited.json", Format.JSON)))
        assertEquals("AppShelf-edited.json", ListEdit.copyName(null))
    }
}
