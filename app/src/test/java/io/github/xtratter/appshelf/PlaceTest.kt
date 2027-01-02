package io.github.xtratter.appshelf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

/** Whose the files in the folder of the local backup are, and how the lists of several phones are shown. */
class PlaceTest {
    private val conflict = ".sync-conflict-20261231-210000-ABCDEFG.json"

    @Test fun everyFileOfTheLocalBackupBelongsToItsPhone() {
        for (device in listOf("POCO F3", "Pixel 8", "SM-G991B", "Мой телефон", "Anna_s phone", "a.b-c_d", "x".repeat(80), "Pixel_new", "Pixel new")) {
            val base = LocalBackup.baseName(device)
            val phone = LocalBackup.phoneName(device)
            assertEquals(phone, FolderFiles.phone(base))
            assertEquals(phone, FolderFiles.phone(LocalBackup.targetFileName(base, 10, 1_798_750_000_000, TimeZone.getTimeZone("UTC"))))
            // after a save that failed it may be the only good one
            assertEquals(phone, FolderFiles.phone(LocalBackup.safetyName(base)))
            assertTrue(FolderFiles.isList(base))
        }
    }

    @Test fun noPhoneHasTheNameOfASafetyCopy() {
        for (device in listOf("Pixel_new", "Pixel/new", "Pixel (new)", "Pixel new"))
            assertTrue(device, LocalBackup.baseName(ListFile.safeName(device)) != LocalBackup.safetyName(LocalBackup.baseName("Pixel")))
    }

    @Test fun aVersionSaysWhenItWasSaved() {
        val tz = TimeZone.getTimeZone("UTC")
        val ms = 1_798_750_000_000
        assertEquals(ms, FolderFiles.savedAt(LocalBackup.targetFileName(LocalBackup.baseName("POCO F3"), 10, ms, tz), tz))
        for (name in listOf(LocalBackup.baseName("POCO F3"), "AppShelf-2026-12-28.json", "links.json")) assertNull(name, FolderFiles.savedAt(name, tz))
    }

    @Test fun filesSavedByHandBelongToNoPhoneButCanBeOpened() {
        val ms = 1_798_750_000_000
        for (name in listOf(ListFile.fileName(ms, Format.JSON), ListFile.fileName(ms, Format.CSV), ListFile.fileName(ms, Format.JSON, selection = true),
            ListFile.fileName(ms, Format.JSON, tag = "Games"), "AppShelf.json", "AppShelf_2026-12-31_210000.json", "AppShelf-2026-12-28 (1).json",
            "AppShelf-POCO F3_2026-12-31_210000-edited.json", "AppShelf-POCO F3-edited (1).json", "AppShelf-edited.json", "AppShelf-edited (1).json", "AppShelf-POCO F3 (1).json",
            "AppShelf-POCO F3_2026-12-31_210000 (1).json", "AppShelf-POCO F3 (conflicted copy 2026-12-31 210000).json", "old.csv")) {
            assertNull(name, FolderFiles.phone(name))
            assertTrue(name, FolderFiles.isList(name))
        }
    }

    @Test fun whatIsNoListIsNotOffered() {
        for (name in listOf("links.json", "links$conflict", FolderFiles.settingsName("POCO F3"), "notes.md", "app__12.apk")) {
            assertNull(name, FolderFiles.phone(name))
            assertFalse(name, FolderFiles.isList(name))
        }
    }

    @Test fun aConflictCopyIsNoPhoneOfItsOwn() {
        assertNull(FolderFiles.phone("AppShelf-POCO F3$conflict"))
        assertNull(FolderFiles.phone("AppShelf-POCO F3_2026-12-31_210000$conflict"))
        assertTrue(FolderFiles.isList("AppShelf-POCO F3$conflict"))
        assertNull(FolderFiles.settingsPhone("AppShelf-settings-POCO F3$conflict"))
    }

    @Test fun linksJsonIsFoundInAnyCaseAndItsConflictCopiesToo() {
        fun file(name: String) = FolderFile(name, name, 0, 0)
        assertEquals("Links.json", FolderFiles.find(listOf(file("old.json"), file("Links.json")), FolderFiles.LINKS)?.name)
        assertEquals("the exact name first", "links.json", FolderFiles.find(listOf(file("Links.json"), file("links.json")), FolderFiles.LINKS)?.name)
        assertNull(FolderFiles.find(listOf(file("links (1).json")), FolderFiles.LINKS))
        assertFalse(FolderFiles.isList("Links.json"))
        assertTrue(FolderFiles.isLinksConflict("links$conflict"))
        for (name in listOf("links.json", "AppShelf-POCO F3$conflict")) assertFalse(name, FolderFiles.isLinksConflict(name))
    }

    @Test fun settingsAreFoundByTheNameTheyAreSavedUnder() {
        assertEquals("AppShelf-settings-POCO F3.json", FolderFiles.settingsName("POCO F3"))
        assertEquals("POCO F3", FolderFiles.settingsPhone(FolderFiles.settingsName("POCO F3")))
        for (name in listOf("AppShelf-settings-.json", "AppShelf-POCO F3.json", "settings.json", "links.json")) assertNull(name, FolderFiles.settingsPhone(name))
    }

    @Test fun listsAreGroupedByPhoneWithTheNewestFirst() {
        fun file(phone: String, name: String, modified: Long) = PlaceFile(phone, name, modified, 1, name)
        val groups = ServerLists.groups(listOf(file("", "AppShelf-2026-12-28.json", 99), file("A", "a1", 1), file("B", "b1", 2), file("A", "a3", 3), file("B", "b2", 2)))
        assertEquals(listOf("A", "B", ""), groups.map { it.phone })   // files of no phone last, however new they are
        assertEquals(listOf("a3", "a1"), groups[0].files.map { it.name })
        assertEquals(listOf("b2", "b1"), groups[1].files.map { it.name })   // the same time: by the date in the name
        assertTrue(ServerLists.groups(emptyList()).isEmpty())
    }
}
