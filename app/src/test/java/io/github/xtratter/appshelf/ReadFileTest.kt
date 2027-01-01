package io.github.xtratter.appshelf

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

/** Files of a place that are gone, too large, damaged or out of reach, and which of several lists is the newest. */
class ReadFileTest {
    private val now = 1_800_000_000_000
    private fun list(created: Long, vararg pkgs: String) = ListFile.write(Snapshot(created, "Phone", pkgs.map { AppInfo(it, it) }), Format.JSON)

    /** The lists of the phone [me] by name: their text, or what reading them throws. */
    private class Lists(val files: Map<String, Any>, override val me: String = "A", val dates: Map<String, Long> = emptyMap()) : Place {
        override fun lists() = files.keys.map { PlaceFile("A", it, dates[it] ?: 0, 1, it) }
        override fun read(f: PlaceFile) = files.getValue(f.name).let { if (it is Exception) throw it else it as String }
        override fun settings() = emptyList<PlaceFile>()
        override fun origin(f: PlaceFile, format: Format?) = ListOrigin.File(f.key, f.name, format)
        override fun saveSettings(text: String) = ""
        override fun links() = ""
        override fun saveLinks(text: String) {}
        override fun error(e: Throwable) = e.toString()
    }

    @Test fun aFileIsReadOnlyUpToALimit() {
        val bytes = ByteArray(200_000) { it.toByte() }
        assertArrayEquals(bytes, bytes.inputStream().readLimited(200_000))
        assertThrows(TooLarge::class.java) { bytes.inputStream().readLimited(199_999) }
        assertArrayEquals(ByteArray(0), ByteArray(0).inputStream().readLimited(10))
    }

    @Test fun whatIsNoListIsToldApartFromWhatCannotBeRead() {
        assertEquals(now, readList(list(now, "x")).created)
        for (text in listOf("", "{", "[1]", """{"format":"other"}""", "a,b\r\n1,2\r\n", list(now))) assertThrows(text, NotAList::class.java) { readList(text) }
    }

    @Test fun historyUsesAllListsOrNone() {
        val good = mapOf("AppShelf-A_2026-12-01_210000.json" to list(now, "x"), "AppShelf-A_2026-12-02_210000.json" to list(now + 1, "x", "y"))
        val v = Lists(good + mapOf("AppShelf-A_2026-12-03_210000.json" to "{ cut off", "AppShelf-A_2026-12-04_210000.json" to Gone(),
            "AppShelf-selected-2026-12-05.json" to "a selection", "AppShelf-A.csv" to "a table")).versions()
        assertEquals(listOf(now, now + 1), v.lists.map { it.created }); assertEquals(1, v.damaged)
        // one that is only out of reach would date an event wrongly
        assertThrows(IOException::class.java) { Lists(good + ("AppShelf-A_2026-12-03_210000.json" to IOException("offline"))).versions() }
        val many = (10..59).associate { "AppShelf-A_2026-12-01_2100$it.json" to list(now + it, "x") }
        assertEquals("the last 40", (20L..59L).map { now + it }, Lists(many).versions().lists.map { it.created })
    }

    @Test fun theNewestListIsFoundByItsOwnDate() {
        // the name has the local time of another zone: by it, or by the date of the file, the older one would win
        val folder = Lists(mapOf("old" to list(now - 9, "x"), "new" to list(now + 5, "x")), dates = mapOf("old" to 1, "new" to 2))
        val server = Lists(mapOf("sent" to list(now, "x")), dates = mapOf("sent" to 99))
        val all = listOf(folder, server).flatMap { p -> p.lists().map { p to it } }
        val files = newestInEach(all)
        assertEquals(listOf("new", "sent"), files.map { it.second.name })
        assertEquals("new", newestList(files).second.name)
        val away = Lists(mapOf("new" to IOException("offline")))
        assertEquals("one place is enough", "sent", newestList(listOf(away to away.lists()[0], files[1])).second.name)
        assertThrows(IOException::class.java) { newestList(listOf(away to away.lists()[0])) }
    }
}
