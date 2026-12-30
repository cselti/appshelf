package io.github.xtratter.appshelf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FdroidTableTest {
    private val text = """
        # AppShelf-categories 1
        # index: 2026-12-28
        # a note
        [games]
        org.chess
        org.go

        [robots]
        org.robot
        [security]
          org.vault
        org.chess
    """.trimIndent() + "\n"

    @Test fun readsTheCategoriesOfApps() {
        val table = FdroidTable.parse(text)
        assertEquals(mapOf("org.chess" to Category.GAMES, "org.go" to Category.GAMES, "org.vault" to Category.SECURITY), table)
        assertNull("a section of a later version is left out", table["org.robot"])
        assertEquals("2026-12-28", FdroidTable.day(text))
        assertEquals(text.replace("\n", "\r\n").let { FdroidTable.parse(it) }, table)
    }

    @Test fun anAppBeforeTheFirstSectionHasNoCategory() {
        assertEquals(emptyMap<String, Category>(), FdroidTable.parse("# AppShelf-categories 1\norg.early\n"))
        assertEquals("", FdroidTable.day("# AppShelf-categories 1\n[games]\n# index: 2026-01-01\n"))
    }

    @Test fun whatAServerSendsInsteadIsNotATable() {
        for (other in listOf("", "404: Not Found", "<html><body>[games]</body></html>", "[games]\norg.chess\n")) {
            assertFalse(other, FdroidTable.valid(other))
            assertTrue(other, runCatching { FdroidTable.parse(other) }.exceptionOrNull() is IllegalArgumentException)
        }
    }

    /** The file that the app downloads from the repository: made by tools/fdroid_categories.py. */
    @Test fun tableOfTheRepositoryHasOnlyCategoriesOfOursAndNoAppTwice() {
        val file = listOf(File("../data/categories.txt"), File("data/categories.txt")).first { it.exists() }
        val table = file.readText()
        assertTrue(FdroidTable.valid(table))
        assertTrue(Regex("\\d{4}-\\d{2}-\\d{2}").matches(FdroidTable.day(table)))
        val lines = table.lines().filter { it.isNotBlank() && !it.startsWith("#") }
        val sections = lines.filter { it.startsWith("[") }.map { it.removeSurrounding("[", "]") }
        assertEquals("an id that the app does not know", emptyList<String>(), sections.filter { Category.byId(it) == null })
        assertEquals(sections.size, sections.toSet().size)
        val apps = lines.filterNot { it.startsWith("[") }
        assertEquals("an app is there twice", apps.size, apps.toSet().size)
        assertEquals(apps.size, FdroidTable.parse(table).size)
        assertTrue("${apps.size} apps", apps.size > 4000)
        assertTrue(apps.all { Regex("[A-Za-z0-9_.]+").matches(it) })
    }

    @Test fun tableComesAfterTheCatalogAndBeforePlayAndAndroid() {
        val app = AppInfo("x", "org.chess", category = Category.PRODUCTIVITY)
        val fdroid = FdroidTable.parse(text)
        val play = PlayCategory.kind(mapOf("org.chess" to "TOOLS", "org.other" to "TOOLS"))
        assertEquals(Category.GAMES, Suggest.first({ null }, { fdroid[it.pkg] }, play)(app))
        assertEquals(Category.EDUCATION, Suggest.first({ Category.EDUCATION }, { fdroid[it.pkg] }, play)(app))
        // an app that the table does not have: Play, then Android
        assertEquals(Category.TOOLS, Suggest.first({ null }, { fdroid[it.pkg] }, play)(app.copy(pkg = "org.other")))
        assertEquals(Category.PRODUCTIVITY, Suggest.first({ null }, { fdroid[it.pkg] }, play)(app.copy(pkg = "org.unknown")))
    }
}
