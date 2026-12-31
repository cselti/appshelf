package io.github.xtratter.appshelf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class TagsTest {
    private val book = TagBook(listOf(Tag("Games", 1), Tag("Later", 2), Tag("Work", 3)), mapOf(
        "chess" to TagEntry(10, listOf("Games")), "mail" to TagEntry(10, listOf("Games", "Work")), "gone" to TagEntry(10, emptyList())))

    private fun TagBook.names(pkg: String) = of(pkg).map { it.name }

    @Test fun freshColorIsNeverUsedEvenWhenThePaletteRunsOut() {
        val random = Random(1)
        val used = ArrayList<Int>()
        repeat(Tags.PALETTE.size + 200) {
            val c = Tags.freshColor(used, random)
            assertFalse(c in used)
            if (it < Tags.PALETTE.size) assertTrue(c in Tags.PALETTE)
            assertEquals("opaque", 0xFF, c ushr 24)
            used += c
        }
        assertEquals(Tags.PALETTE.size, Tags.PALETTE.toSet().size)
    }

    @Test fun freshColorIsRandom() {
        assertTrue((0 until 50).map { Tags.freshColor(emptyList(), Random(it)) }.toSet().size > 5)
    }

    @Test fun cleansNames() {
        assertEquals("Food & drinks", Tags.clean("  Food &\n drinks; "))
        assertEquals("", Tags.clean(" ; "))
        assertEquals(Tags.MAX_NAME, Tags.clean("x".repeat(100)).length)
        val cut = Tags.clean("x".repeat(Tags.MAX_NAME - 1) + "🎮")
        assertFalse(cut.last().isHighSurrogate())
        assertEquals(listOf("a", "B"), Tags.clean(listOf("a", " A ", "", "B")))
    }

    @Test fun createsATagWithoutApps() {
        val b = Tags.put(book, null, " Kids ", 7, 20)
        assertEquals(listOf("Games", "Kids", "Later", "Work"), b.tags.map { it.name })
        assertEquals(7, b.find("kids")!!.color)
        assertEquals(book.apps, b.apps)
    }

    @Test fun namesAreUniqueIgnoringCase() {
        assertFalse(Tags.canName(book, null, "games"))
        assertFalse(Tags.canName(book, "Work", "GAMES"))
        assertFalse(Tags.canName(book, null, "  "))
        assertTrue(Tags.canName(book, "Games", "GAMES"))
        assertSame(book, Tags.put(book, null, "games", 7, 20))
        assertSame(book, Tags.put(book, "Work", "games", 7, 20))
    }

    @Test fun renameFollowsToTheApps() {
        val b = Tags.put(book, "Games", "Play", 1, 20)
        assertEquals(listOf("Play"), b.names("chess"))
        assertEquals(listOf("Play", "Work"), b.names("mail"))
        assertEquals(20, b.apps.getValue("chess").updated)
        assertEquals(book.apps["gone"], b.apps["gone"])
        assertNull(b.find("Games"))
    }

    @Test fun changeOfCaseAloneIsARenameToo() {
        assertEquals(TagEntry(20, listOf("GAMES")), Tags.put(book, "Games", "GAMES", 1, 20).apps["chess"])
    }

    @Test fun newColorDoesNotMakeEntriesNewer() {
        val b = Tags.put(book, "Games", "Games", 9, 20)
        assertEquals(9, b.of("chess").single().color)
        assertEquals(book.apps, b.apps)
    }

    @Test fun deleteKeepsTheAppsAndRemembersTheTime() {
        val b = Tags.delete(book, "Games", 20)
        assertEquals(listOf("Later", "Work"), b.tags.map { it.name })
        assertEquals(TagEntry(20, emptyList()), b.apps["chess"])
        assertEquals(TagEntry(20, listOf("Work")), b.apps["mail"])
    }

    @Test fun changeTouchesOnlyAppsThatChange() {
        val b = Tags.change(book, setOf("chess", "mail", "new"), setOf("work", "unknown"), emptySet(), 20)
        assertEquals(TagEntry(20, listOf("Games", "Work")), b.apps["chess"])
        assertEquals(TagEntry(10, listOf("Games", "Work")), b.apps["mail"])   // had it already
        assertEquals(TagEntry(20, listOf("Work")), b.apps["new"])
        assertEquals(book, Tags.change(book, setOf("other"), emptySet(), setOf("Games"), 20))
    }

    @Test fun changeWinsOverTheEntryItReplacesEvenIfTheClockWentBack() {
        assertEquals(11, Tags.change(book, setOf("chess"), emptySet(), setOf("Games"), 5).apps.getValue("chess").updated)
    }

    @Test fun loadsTagsOnAnEmptyPhone() {
        val b = Tags.load(TagBook(), book.apps.filterValues { it.tags.isNotEmpty() }, Random(1))
        assertEquals(listOf("Games", "Work"), b.tags.map { it.name })
        assertEquals(2, b.tags.map { it.color }.toSet().size)
        assertEquals(listOf("Games", "Work"), b.names("mail"))
    }

    @Test fun newerTagsWinWhenLoading() {
        val b = Tags.load(book, mapOf("chess" to TagEntry(5, listOf("Old")), "mail" to TagEntry(30, listOf("New", "games")),
            "csv" to TagEntry(0, listOf("WORK"))))
        assertEquals(listOf("Games"), b.names("chess"))
        assertEquals(TagEntry(30, listOf("Games", "New")), b.apps["mail"])   // in this phone's spelling
        assertEquals(listOf("Work"), b.names("csv"))
        assertEquals(listOf("Games", "Later", "New", "Work"), b.tags.map { it.name })   // «Old» is not created
    }

    @Test fun olderListDoesNotBringBackADeletedOrRenamedTag() {
        val list = book.apps.filterValues { it.tags.isNotEmpty() }
        val deleted = Tags.delete(book, "Games", 20)
        assertSame(deleted, Tags.load(deleted, list))
        val renamed = Tags.put(book, "Games", "Play", 1, 20)
        assertSame(renamed, Tags.load(renamed, list))
    }

    @Test fun lettersWithSeveralLowerCaseFormsDoNotBreakLoading() {
        val b = Tags.load(TagBook(), mapOf("a" to TagEntry(1, listOf("ς")), "b" to TagEntry(1, listOf("σ", "ſ", "s"))))
        assertEquals(3, b.names("b").size)
    }

    @Test fun fileRoundTrip() {
        assertEquals(book, Tags.parse(Tags.write(book)))
        assertEquals(TagBook(), Tags.parse(""))
        val negative = TagBook(listOf(Tag("Red", Tags.PALETTE[0])))
        assertEquals(negative, Tags.parse(Tags.write(negative)))
    }

    @Test(expected = IllegalArgumentException::class) fun rejectsOtherJson() { Tags.parse("""{"tags": []}""") }

    @Test fun appsWithAnyOfSeveralTags() {
        assertEquals(setOf("chess", "mail"), book.withAny(listOf("games", "Work")))
        assertEquals(setOf("mail"), book.withAny(setOf("Work", "unknown")))
        assertEquals(emptySet<String>(), book.withAny(setOf("Later")))
        // nothing is chosen, or only tags that this phone does not have: no limit rather than an empty list
        assertNull(book.withAny(emptySet()))
        assertNull(book.withAny(setOf("unknown")))
        assertEquals(listOf("Games", "Work"), book.known(listOf("work", "GAMES", "x")).map { it.name })
    }

    @Test fun tagsFromSettingsAddAndRecolorButDeleteNothing() {
        val b = Tags.define(book, listOf(Tag("games", 9), Tag("Kids", 5), Tag("kids", 5)))
        assertEquals(listOf(Tag("Games", 9), Tag("Kids", 5), Tag("Later", 2), Tag("Work", 3)), b.tags)
        assertEquals("which apps have the tags does not change", book.apps, b.apps)
        // a list opened afterwards keeps the colours from the settings
        val fresh = Tags.load(Tags.define(TagBook(), book.tags), mapOf("chess" to TagEntry(1, listOf("Games"))))
        assertEquals(1, fresh.of("chess").single().color)
    }

    @Test fun categoryIsWrittenOnlyIfATagHasOne() {
        assertFalse("files of tags without categories stay as they were", "category" in Tags.write(book))
        val with = book.copy(tags = book.tags.map { if (it.name == "Games") it.copy(category = Category.GAMES) else it })
        assertEquals(with, Tags.parse(Tags.write(with)))
        assertEquals(with.tags, Tags.parseTags(Tags.tagsJson(with.tags)))
        assertEquals(1, Regex("\"category\"").findAll(Tags.write(with)).count())
        // a category of a later version: the tag stays, without it
        val later = Tags.write(with).replace("\"games\"", "\"robots\"")
        assertEquals(book, Tags.parse(later))
    }

    @Test fun renameAndNewColourKeepTheCategory() {
        val with = Tags.own(book, "games", Category.GAMES)
        assertEquals("the apps' entries are not newer", book.apps, with.apps)
        val renamed = Tags.put(with, "Games", "Play", 9, 20)
        assertEquals(Tag("Play", 9, Category.GAMES), renamed.find("play"))
        assertEquals(Tag("Play", 9, Category.GAMES), renamed.forCategory(Category.GAMES))
        assertNull(Tags.put(with, null, "Kids", 7, 20).find("Kids")!!.category)
        assertNull("deleted with the tag", Tags.delete(with, "Games", 20).forCategory(Category.GAMES))
        // a saved list has no categories and takes none away
        assertEquals(with.tags, Tags.load(with, mapOf("chess" to TagEntry(50, listOf("Work")))).tags)
    }

    @Test fun onlyOneTagHasACategory() {
        val games = Tags.own(book, "Games", Category.GAMES)
        assertSame(games, Tags.own(games, "Games", Category.GAMES))
        assertSame(games, Tags.own(games, "unknown", Category.GAMES))
        val moved = Tags.own(games, "Later", Category.GAMES)
        assertEquals(listOf(null, Category.GAMES, null), moved.tags.map { it.category })
        // a file that was changed by hand
        val twice = Tags.parseTags(Tags.tagsJson(listOf(Tag("A", 1, Category.MUSIC), Tag("B", 2, Category.MUSIC), Tag("C", 3, Category.NEWS))))
        assertEquals(listOf(Category.MUSIC, null, Category.NEWS), twice.map { it.category })
    }

    @Test fun settingsBringTheCategoriesOfTheirTags() {
        val here = Tags.own(Tags.own(book, "Later", Category.SOCIAL), "Work", Category.NEWS)
        // the file has no categories: those here stay
        assertEquals(here.tags, Tags.define(here, book.tags).tags)
        // the file knows Games, and has the category of «Later» on another tag
        val b = Tags.define(here, listOf(Tag("games", 1, Category.GAMES), Tag("Chat", 8, Category.SOCIAL)))
        assertEquals(listOf(Tag("Chat", 8, Category.SOCIAL), Tag("Games", 1, Category.GAMES), Tag("Later", 2), Tag("Work", 3, Category.NEWS)), b.tags)
        assertEquals(book.apps, b.apps)
    }

    @Test fun settingsKeepNamesAndColors() {
        assertEquals(book.tags, Tags.parseTags(Tags.tagsJson(book.tags)))
        assertEquals("a file from an older version", emptyList<Tag>(), Tags.parseTags(null))
    }

    @Test fun chosenTagsFollowRenameAndDelete() {
        assertEquals(setOf("Work", "Play"), Tags.replaced(setOf("games", "Work"), "Games", "Play"))
        assertEquals(setOf("Work"), Tags.replaced(setOf("Games", "Work"), "Games", null))
        assertEquals(setOf("Work"), Tags.replaced(setOf("Work"), "Games", "Play"))
    }

    @Test fun filterByTagsAndWithoutTags() {
        // «mail» has lost its only tag, and the tag of «old» is not here any more
        val b = TagBook(listOf(Tag("Games", 1), Tag("Work", 2)),
            mapOf("chess" to TagEntry(1, listOf("Games")), "docs" to TagEntry(1, listOf("Work")), "mail" to TagEntry(2, emptyList()), "old" to TagEntry(1, listOf("Gone"))))
        fun shown(names: Set<String>, untagged: Boolean) = listOf("chess", "docs", "mail", "old", "plain").filter { b.matches(it, names, untagged) }
        assertEquals("no filter", listOf("chess", "docs", "mail", "old", "plain"), shown(emptySet(), false))
        assertEquals(listOf("chess"), shown(setOf("games"), false))
        assertEquals(listOf("mail", "old", "plain"), shown(emptySet(), true))
        assertEquals("they add up", listOf("docs", "mail", "old", "plain"), shown(setOf("Work"), true))
    }

    // ---------- tags in saved lists ----------

    @Test fun listByTagsOrByTickedApps() {
        fun pkgs(names: Set<String>, excluded: Set<String> = emptySet(), only: Set<String>? = null, skipped: Set<String> = emptySet()) =
            ListFile.chosen(apps, true, excluded, only, book.withAny(names), skipped).map { it.pkg }
        assertEquals(listOf("chess", "mail", "plain"), pkgs(emptySet()))
        assertEquals("ticked apps", listOf("mail", "plain"), pkgs(emptySet(), skipped = setOf("chess")))
        assertEquals(listOf("chess", "mail"), pkgs(setOf("Games", "Work")))
        assertEquals("by tags, ticks of apps do not matter", listOf("chess", "mail"), pkgs(setOf("Games"), skipped = setOf("chess", "mail", "plain")))
        assertEquals("no app has the tag", emptyList<String>(), pkgs(setOf("Later")))
        assertEquals("left out apps stay out", listOf("mail"), pkgs(setOf("Games"), excluded = setOf("chess")))
        assertEquals("either way", listOf("plain"), pkgs(emptySet(), excluded = setOf("chess"), skipped = setOf("mail")))
        assertEquals("a selection is saved as it is", listOf("plain"), pkgs(setOf("Games"), only = setOf("plain"), skipped = setOf("plain")))
    }

    private val apps = listOf(AppInfo("Chess", "chess"), AppInfo("Mail", "mail"), AppInfo("Plain", "plain"))
    private val tags = mapOf("chess" to TagEntry(10, listOf("Games")), "mail" to TagEntry(11, listOf("Food, drinks", "Work")))
    private val list = Snapshot(1_760_000_000_000, "Phone", apps, tags = tags)

    @Test fun jsonKeepsNamesAndDatesButNoColors() {
        val json = ListFile.write(list, Format.JSON)
        assertEquals(list, ListFile.read(json))
        assertFalse("color" in json)
    }

    @Test fun csvKeepsNames() {
        val csv = ListFile.write(list, Format.CSV)
        assertTrue(csv, "\"Food, drinks; Work\"" in csv)
        assertEquals(tags.mapValues { it.value.copy(updated = 0) }, ListFile.read(csv).tags)
        assertEquals(Format.CSV, ListFile.ownFormat(csv))
    }

    @Test fun csvHasATagsColumnOnlyIfThereAreTags() {
        val head = ListFile.write(list.copy(tags = mapOf("chess" to TagEntry(10, emptyList()))), Format.CSV).lines().first()
        assertTrue(head, head.endsWith(",links,note"))
        assertTrue(ListFile.write(list, Format.CSV).lines().first().endsWith(",note,tags"))
    }

    @Test fun csvOfAnotherProgramIsNotRewrittenIfItsTagsWouldChange() {
        fun format(cell: String) = ListFile.ownFormat("package,tags\r\nchess,$cell\r\n")
        assertEquals(Format.CSV, format(""))
        assertEquals(Format.CSV, format("Games;Work"))
        assertNull("cut", format("x".repeat(Tags.MAX_NAME + 1)))
        assertNull("repeated", format("Games;games"))
        assertNull("spaces", format("My  games"))
    }

    @Test fun laterCsvWinsOverAnEarlierOne() {
        val first = Tags.load(book, mapOf("csv" to TagEntry(0, listOf("Work"))))
        val second = Tags.load(first, mapOf("csv" to TagEntry(0, listOf("Games")), "chess" to TagEntry(0, listOf("Work"))))
        assertEquals(listOf("Games"), second.names("csv"))
        assertEquals("tags set on the phone have a date", listOf("Games"), second.names("chess"))
    }

    @Test fun tagsOfAnAppAreInTheOrderOfTheRow() {
        val b = TagBook(listOf(Tag("b", 1), Tag("a", 2)), mapOf("x" to TagEntry(1, listOf("a", "b"))))
        assertEquals(listOf("b", "a"), b.names("x"))
    }

    @Test fun cutKeepsWholeCharacters() {
        assertEquals("a", ListFile.cut("a\uD840\uDC00b", 2))
        assertEquals("a\uD840\uDC00", ListFile.cut("a\uD840\uDC00b", 3))
        assertEquals("AppShelf-selected-" + "a".repeat(59) + "-", ListFile.fileName(86_400_000L * 2, Format.CSV, tag = "a".repeat(59) + "\uD840\uDC00").substringBefore("1970"))
    }

    @Test fun markdownHasATagsColumnOnlyIfThereAreTags() {
        val md = ListFile.write(list, Format.MARKDOWN)
        assertTrue(md, "| Installed | Tags |\n|---|---|---|---|---|\n" in md)
        assertTrue(md, "| Food, drinks, Work |" in md)
        assertFalse("Tags" in ListFile.write(list.copy(tags = emptyMap()), Format.MARKDOWN))
    }

    @Test fun listsWithoutTagsStayAsTheyWere() {
        val plain = list.copy(tags = emptyMap())
        assertFalse("tags" in ListFile.write(plain, Format.JSON))
        assertEquals(emptyMap<String, TagEntry>(), ListFile.read("label,package,note\r\nA,a,x\r\n").tags)
        assertNotEquals(LocalBackup.contentFingerprint(plain), LocalBackup.contentFingerprint(list))
    }

    @Test fun editingAListKeepsTheTagsOfItsOwnApps() {
        val mine = mapOf("chess" to TagEntry(20, listOf("Private")), "mail" to TagEntry(20, emptyList()), "new" to TagEntry(5, listOf("New")),
            "elsewhere" to TagEntry(50, listOf("Work")))
        val installed = listOf(AppInfo("New", "new"))
        val s = ListEdit.apply(list, installed, setOf("plain"), emptyMap(), mine)
        assertEquals("this phone's tags only for the added app", tags + ("new" to mine["new"]), s.tags)
        assertEquals(setOf("chess"), ListEdit.apply(list, emptyList(), setOf("mail"), emptyMap()).tags.keys)
        // a CSV has no dates, but tags changed in a spreadsheet must survive an edit too
        val csv = ListFile.read(ListFile.write(list, Format.CSV))
        assertEquals(csv.tags["chess"], ListEdit.apply(csv, emptyList(), setOf("plain"), emptyMap(), mine).tags["chess"])
    }

    @Test fun editingAListTakesTagsChangedWhileItIsOpen() {
        val mine = mapOf("chess" to TagEntry(20, listOf("Before")), "mail" to TagEntry(30, listOf("After")))
        val s = ListEdit.apply(list, emptyList(), setOf("plain"), emptyMap(), mine, opened = 25)
        assertEquals(mapOf("chess" to tags["chess"], "mail" to mine["mail"]), s.tags)
    }

    @Test fun removalOfTheLastTagReachesAnotherPhone() {
        val here = Tags.delete(book, "Games", 20)
        val sent = Snapshot(1, "", apps, tags = here.apps.filterKeys { it == "chess" })
        val read = ListFile.read(ListFile.write(sent, Format.JSON))
        assertEquals(sent, read)
        assertEquals(emptyList<Tag>(), Tags.load(book, read.tags).of("chess"))
        // CSV and Markdown have nothing to say about it
        assertEquals(emptyMap<String, TagEntry>(), ListFile.read(ListFile.write(sent, Format.CSV)).tags)
        assertFalse("Tags" in ListFile.write(sent, Format.MARKDOWN))
    }

    @Test fun limitedListIsNotTakenForTheWholePhone() {
        val whole = Snapshot(1_000, "", apps)
        val limited = Snapshot(2_000, "", apps.take(1), limited = listOf("Games"))
        assertEquals(limited, ListFile.read(ListFile.write(limited, Format.JSON)))
        fun gone(vararg lists: Snapshot) = History.fromVersions(lists.toList()).filter { it.kind == History.Kind.UNINSTALLED }.map { it.pkg }
        assertFalse("limitedToTags" in ListFile.write(whole, Format.JSON))
        assertEquals("nothing was uninstalled", emptyList<String>(), gone(whole, limited, whole.copy(created = 3_000)))
        assertEquals(listOf("chess"), gone(whole, limited, Snapshot(3_000, "", apps.drop(1))))
    }

    @Test fun settingsKeepWhichAppsHaveTheTags() {
        assertEquals(book.apps, Tags.parseApps(Tags.appsJson(book.apps)))
        assertEquals("a file from an older version", emptyMap<String, TagEntry>(), Tags.parseApps(null))
        val restored = Tags.load(Tags.define(TagBook(), book.tags), book.apps)
        assertEquals(book, restored)
        // what was changed on this phone later stays
        val later = Tags.change(book, setOf("chess"), setOf("Work"), setOf("Games"), 50)
        assertEquals(later, Tags.load(Tags.define(later, book.tags), book.apps))
    }

    @Test fun fileNameOfATag() {
        val ms = 1_760_000_000_000
        val day = ListFile.date(ms)
        assertEquals("AppShelf-selected-Games-$day.json", ListFile.fileName(ms, Format.JSON, selection = true, tag = "Games"))
        assertEquals("AppShelf-selected-a_b-$day.csv", ListFile.fileName(ms, Format.CSV, selection = true, tag = "a/b"))
        assertEquals("AppShelf-selected-Games-Work-$day.json", ListFile.fileName(ms, Format.JSON, tag = "Games-Work"))
        assertEquals("AppShelf-$day.json", ListFile.fileName(ms, Format.JSON, tag = ""))
        for (tag in listOf("x".repeat(500), "Games", "2026-10-20_210000", "🎮")) {
            val name = ListFile.fileName(ms, Format.JSON, selection = true, tag = tag)
            // neither taken for the whole list of a phone nor deleted as an old backup
            assertTrue(ListFile.isSelection(name))
            for (base in listOf(Sync.FILE, LocalBackup.baseName("selected"), LocalBackup.baseName("Pixel 8")))
                assertFalse(ListFile.isVersionOf(name, base))
        }
    }
}
