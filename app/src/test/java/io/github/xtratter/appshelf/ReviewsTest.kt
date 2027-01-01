package io.github.xtratter.appshelf

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ReviewsTest {
    @get:Rule val dir = TemporaryFolder()

    private val apps = listOf(AppInfo("Both", "both"), AppInfo("Noted", "noted"), AppInfo("Plain", "plain"), AppInfo("Rated", "rated"))
    private val book = ReviewBook(
        mapOf("both" to NoteEntry(10, "Вход через Госуслуги\nsecond line"), "noted" to NoteEntry(11, "a, \"b\" | c")),
        mapOf("both" to RateEntry(20, 4), "rated" to RateEntry(21, 1)))
    private val list = Snapshot(1_760_000_000_000, "Phone", apps, reviews = book)
    private val link = Link("https://a.example")

    /** The book without dates, as it comes from a CSV. */
    private fun undated(b: ReviewBook) = ReviewBook(b.notes.mapValues { it.value.copy(updated = 0) }, b.rates.mapValues { it.value.copy(updated = 0) },
        b.favorites.mapValues { it.value.copy(updated = 0) })

    // ---------- changing and merging ----------

    @Test fun noteAndRatingDoNotDependOnEachOther() {
        val rated = Reviews.setRate(ReviewBook(), "x", 5, 100)
        assertEquals(5, rated.rate("x")); assertEquals("", rated.note("x"))
        val noted = Reviews.setNote(ReviewBook(), "x", " text\n", 100)
        assertEquals("text", noted.note("x")); assertEquals(0, noted.rate("x"))
        assertEquals(book.notes, Reviews.setRate(book, "both", 2, 100).notes)
        assertEquals(book.rates, Reviews.setNote(book, "both", "new", 100).rates)
        assertEquals(book.notes, Reviews.setRate(book, "both", 0, 100).notes)
        assertEquals(book.rates, Reviews.setNote(book, "both", "", 100).rates)
    }

    @Test fun removedOnesStayWithTheirDate() {
        val b = Reviews.setNote(Reviews.setRate(book, "both", 0, 100), "both", "  ", 101)
        assertEquals(RateEntry(100, 0), b.rates["both"])
        assertEquals(NoteEntry(101, ""), b.notes["both"])
        assertEquals("an older list does not bring them back", b, Reviews.merge(b, book))
        assertEquals("and the other phone loses them", b, Reviews.merge(book, b))
    }

    @Test fun sameValueKeepsItsDate() {
        assertSame(book, Reviews.setNote(book, "noted", "a, \"b\" | c ", 100))
        assertSame(book, Reviews.setRate(book, "rated", 1, 100))
        assertSame("there was nothing to remove", book, Reviews.setRate(Reviews.setNote(book, "plain", "", 100), "plain", 0, 100))
    }

    @Test fun changeIsNewerEvenIfTheClockWentBack() {
        assertEquals(RateEntry(21, 5), Reviews.setRate(book, "both", 5, 3).rates["both"])
        assertEquals(NoteEntry(11, "new"), Reviews.setNote(book, "both", "new", 3).notes["both"])
    }

    @Test fun changesFromDifferentPhonesAreAllKept() {
        val before = mapOf("both" to LinkEntry(5, emptyList()))
        val linked = mapOf("both" to LinkEntry(300, listOf(link)))
        val noted = Reviews.setNote(book, "both", "new note", 100)
        val rated = Reviews.setRate(book, "both", 2, 200)
        for (b in listOf(Reviews.merge(noted, rated), Reviews.merge(rated, noted))) {
            assertEquals("new note", b.note("both"))
            assertEquals(2, b.rate("both"))
            // through the file on the server
            val file = Links.writeMine(linked, b)
            assertEquals(linked, Entry.merge(before, Links.parseMine(file)))
            assertEquals(b, Reviews.merge(book, Links.parseReviews(file)))
        }
    }

    @Test fun withoutADateOnlyWhatThePhoneHasNotDated() {
        val csv = ReviewBook(mapOf("both" to NoteEntry(0, "csv"), "rated" to NoteEntry(0, "csv")), mapOf("both" to RateEntry(0, 1), "noted" to RateEntry(0, 3)))
        val b = Reviews.merge(book, csv)
        assertEquals(book.note("both"), b.note("both")); assertEquals(4, b.rate("both"))
        assertEquals("csv", b.note("rated")); assertEquals(3, b.rate("noted"))
        assertEquals("of two CSV files the later one wins", 5, Reviews.merge(b, ReviewBook(rates = mapOf("noted" to RateEntry(0, 5)))).rate("noted"))
        assertEquals("the same for links", listOf(link),
            Entry.merge(mapOf("x" to LinkEntry(0, listOf(Link("https://b.example")))), mapOf("x" to LinkEntry(0, listOf(link)))).getValue("x").links)
    }

    @Test fun filtersByRatingAndNote() {
        fun pkgs(b: ReviewBook, rates: Set<Int>, noted: Boolean) = apps.map { it.pkg }.filter { b.matches(it, rates, noted) }
        assertEquals("no filter", apps.map { it.pkg }, pkgs(book, emptySet(), false))
        assertEquals(listOf("both"), pkgs(book, setOf(4), false))
        assertEquals("any of the ratings", listOf("both", "rated"), pkgs(book, setOf(1, 4), false))
        assertEquals(listOf("both", "noted"), pkgs(book, emptySet(), true))
        assertEquals("both conditions", listOf("both"), pkgs(book, setOf(1, 4), true))
        assertEquals(emptyList<String>(), pkgs(book, setOf(1), true))
        val removed = Reviews.setNote(Reviews.setRate(book, "both", 0, 100), "both", "", 100)
        assertEquals(listOf("rated"), pkgs(removed, setOf(1, 4), false))
        assertEquals(listOf("noted"), pkgs(removed, emptySet(), true))
    }

    // ---------- values in files ----------

    @Test fun ratingIsAWholeNumberFromOneToFive() {
        for (n in 1..5) assertEquals(n, Reviews.parseRate(" $n "))
        for (s in listOf("", "0", "6", "-1", "4.5", "x", "★★★", "99999999999")) assertEquals(s, 0, Reviews.parseRate(s))
        fun json(rate: String) = ListFile.read("""{"format": "AppShelf", "apps": [{"package": "x", "rate": $rate, "rateUpdated": 0}]}""").reviews.rates
        assertEquals(mapOf("x" to RateEntry(0, 3)), json("3"))
        for (s in listOf("0", "6", "4.5", "null", "\"x\"")) assertEquals(s, emptyMap<String, RateEntry>(), json(s))
    }

    @Test fun ownFileKeepsEverything() {
        val b = Reviews.setRate(Reviews.setNote(book, "noted", "", 100), "rated", 0, 100)
        assertEquals(b, Reviews.parse(Reviews.write(b)))
        assertEquals(ReviewBook(), Reviews.parse(Reviews.write(ReviewBook())))
    }

    @Test(expected = IllegalArgumentException::class) fun rejectsOtherJson() { Reviews.parse("""{"apps": {}}""") }

    // ---------- saved lists ----------

    @Test fun jsonKeepsValuesAndDates() {
        val json = ListFile.write(list, Format.JSON)
        assertEquals(list, ListFile.read(json))
        val saved = JSONObject(json).getJSONArray("apps").let { a -> (0 until a.length()).map { a.getJSONObject(it) }.associateBy { it.getString("package") } }
        assertEquals(4, saved.getValue("both").get("rate"))
        assertEquals(10L, saved.getValue("both").getLong("noteUpdated"))
        assertEquals(20L, saved.getValue("both").getLong("rateUpdated"))
        assertFalse(saved.getValue("noted").has("rate"))
        assertFalse(saved.getValue("rated").has("note"))
        assertFalse(saved.getValue("both").has("linksUpdated"))
    }

    @Test fun csvHasTheRatingInItsLastColumn() {
        val csv = ListFile.write(list, Format.CSV)
        val rows = ListFile.csvRows(csv)
        assertEquals(listOf("note", "rate"), rows[0].takeLast(2))
        assertEquals(listOf("4", "", "", "1"), rows.drop(1).map { it.last() })
        assertEquals(undated(book), ListFile.read(csv).reviews)
        assertEquals(Format.CSV, ListFile.ownFormat(csv))
        val tagged = ListFile.write(list.copy(tags = mapOf("plain" to TagEntry(1, listOf("Games")))), Format.CSV)
        assertEquals(listOf("note", "tags", "rate"), ListFile.csvRows(tagged)[0].takeLast(3))
        assertEquals(undated(book), ListFile.read(tagged).reviews)
    }

    @Test fun markdownShowsAStar() {
        val md = ListFile.write(list, Format.MARKDOWN)
        assertTrue(md, "| Installed | Rate | Note |\n|---|---|---|---|---|---|\n" in md)
        assertTrue(md, "`both` | UNKNOWN |  | 4 ⭐ | Вход через Госуслуги second line |\n" in md)
        assertTrue(md, "`plain` | UNKNOWN |  |  |  |\n" in md)
    }

    @Test fun listsWithoutRatingsStayAsTheyWere() {
        val s = list.copy(reviews = book.copy(rates = mapOf("both" to RateEntry(30, 0))).only(apps.mapTo(HashSet()) { it.pkg }))
        assertFalse(Regex("\"rate(Updated)?\"") in ListFile.write(s, Format.JSON))
        assertTrue(ListFile.write(s, Format.CSV).lines().first().endsWith(",links,note"))
        assertFalse("| Rate |" in ListFile.write(s, Format.MARKDOWN))
    }

    @Test fun listSaysNothingAboutWhatWasRemoved() {
        val b = Reviews.setNote(Reviews.setRate(book, "rated", 0, 100), "noted", "", 100)
        assertEquals(ReviewBook(mapOf("both" to book.notes["both"]!!), mapOf("both" to book.rates["both"]!!)), b.only(apps.mapTo(HashSet()) { it.pkg }))
        assertEquals("other apps are not in it", ReviewBook(), book.only(setOf("plain")))
    }

    @Test fun csvOfAnotherProgramIsNotRewrittenIfItsRatingsWouldChange() {
        fun format(cell: String) = ListFile.ownFormat("package,rate\r\nboth,$cell\r\n")
        for (s in listOf("", "1", "5")) assertEquals(s, Format.CSV, format(s))
        for (s in listOf("0", "10", "4.5", "good")) assertNull(s, format(s))
    }

    @Test fun olderListsHaveOneDateForLinksAndNote() {
        fun read(fields: String) = ListFile.read("""{"format": "AppShelf", "apps": [{"package": "both", $fields}]}""")
        val s = read(""""links": [{"url": "https://a.example"}], "note": "old", "linksUpdated": 50""")
        assertEquals(mapOf("both" to LinkEntry(50, listOf(link))), s.links)
        assertEquals(mapOf("both" to NoteEntry(50, "old")), s.reviews.notes)
        // only links: they are newer than the note on the phone, but the note stays
        assertEquals(book, Reviews.merge(book, read(""""links": [{"url": "https://a.example"}], "linksUpdated": 50""").reviews))
        // only a note: the links on the phone stay
        assertEquals(emptyMap<String, LinkEntry>(), read(""""note": "old", "linksUpdated": 50""").links)
    }

    @Test fun editedListHasTheNewerNotesAndRatings() {
        val mine = ReviewBook(mapOf("both" to NoteEntry(9, "older"), "new" to NoteEntry(1, "own")), mapOf("both" to RateEntry(30, 5), "rated" to RateEntry(30, 0), "elsewhere" to RateEntry(30, 3)))
        val s = ListEdit.apply(list, listOf(AppInfo("New", "new")), setOf("noted"), emptyMap(), myReviews = mine)
        assertEquals(ReviewBook(mapOf("both" to book.notes["both"]!!, "new" to NoteEntry(1, "own")), mapOf("both" to RateEntry(30, 5))), s.reviews)
        assertEquals(s, ListFile.read(ListFile.write(s, Format.JSON)))
    }

    /** A CSV changed in a spreadsheet: the app x with these values and y without any. */
    private fun sheet(link: String, note: String, rate: String) = ListFile.read("package,links,note,rate\r\nx,$link,$note,$rate\r\ny,,,\r\n")
    private fun values(links: Map<String, LinkEntry>, b: ReviewBook, pkg: String = "x") = listOf(links[pkg]?.links?.singleOrNull()?.url.orEmpty(), b.note(pkg), b.rate(pkg))

    @Test fun editingACsvKeepsWhatWasChangedInASpreadsheet() {
        val csv = sheet("https://sheet.example", "sheet", "5")
        val new = listOf(AppInfo("New", "new"))
        // the phone's own values: from an earlier CSV, and set by hand
        for (date in listOf(0L, 1000L)) {
            val mine = listOf("x", "y", "new").associateWith { LinkEntry(date, listOf(link)) }
            val my = ReviewBook(mine.mapValues { NoteEntry(date, "phone") }, mine.mapValues { RateEntry(date, 3) })
            val s = ListEdit.apply(csv, new, emptySet(), mine, opened = 2000, myReviews = my)
            assertEquals(listOf("https://sheet.example", "sheet", 5), values(s.links, s.reviews))
            assertEquals("cleared cells stay empty", listOf("", "", 0), values(s.links, s.reviews, "y"))
            assertEquals("an added app has the user's own", listOf(link.url, "phone", 3), values(s.links, s.reviews, "new"))
            val json = ListEdit.apply(csv.copy(created = 1500), new, emptySet(), mine, opened = 2000, myReviews = my)
            assertEquals("a JSON list made from a CSV has no dates either", listOf("https://sheet.example", "sheet", 5), values(json.links, json.reviews))
        }
        val later = ReviewBook(mapOf("x" to NoteEntry(2000, "")), mapOf("x" to RateEntry(2001, 1)))
        val s = ListEdit.apply(csv, emptyList(), emptySet(), emptyMap(), opened = 2000, myReviews = later)
        assertEquals("changed while the list is open", listOf("https://sheet.example", "", 1), values(s.links, s.reviews))
    }

    /** One phone in the steps of LinkStore.sync: read all its places, merge, write where it differs. */
    private class Phone(vararg val places: Array<String>) { var links = emptyMap<String, LinkEntry>(); var book = ReviewBook() }

    private fun Phone.open(s: Snapshot, now: Long) { links = Entry.merge(links, Links.opened(s.links, links, now)); book = Reviews.merge(book, Reviews.opened(s.reviews, book, now)) }

    /** Returns how many places were written. */
    private fun Phone.sync(): Int {
        val found = places.map { Links.parseMine(it[0]) to Links.parseReviews(it[0]) }
        for ((l, r) in found) { links = Entry.merge(links, l); book = Reviews.merge(book, r) }
        return places.indices.count { i -> (found[i] != links to book).also { if (it) places[i][0] = Links.writeMine(links, book) } }
    }

    @Test fun theCsvOpenedLastWinsOnAllPhones() {
        val now = 1_800_000_000_000
        val server = arrayOf("")
        val a = Phone(server); val b = Phone(server)
        a.open(sheet("https://a.example", "first", "3"), now); a.sync(); b.sync()
        b.open(sheet("https://b.example", "second", "5"), now + 5000); b.sync(); a.sync()
        for (p in listOf(a, b)) assertEquals(listOf<Any>("https://b.example", "second", 5), values(p.links, p.book))
        assertEquals("nothing is sent again and again", 0, (1..3).sumOf { a.sync() + b.sync() })
        // what was set by hand on a phone is newer than any CSV, whenever that is opened
        b.book = Reviews.setRate(b.book, "x", 1, now + 6000); b.sync()
        a.open(sheet("https://c.example", "third", "4"), now + 60_000); a.sync(); b.sync()
        for (p in listOf(a, b)) assertEquals(listOf<Any>("https://c.example", "third", 1), values(p.links, p.book))
        // two lists in the same second, or after the clock was moved back: the later one counts
        a.open(sheet("https://d.example", "fourth", ""), now + 60_000); a.open(sheet("https://e.example", "fifth", ""), now); a.sync(); b.sync()
        assertEquals(listOf<Any>("https://e.example", "fifth", 1), values(b.links, b.book))
        assertEquals("entries with a date keep it", list.reviews, Reviews.opened(list.reviews, ReviewBook(), now))
    }

    @Test fun anOlderCopyInTheFolderDoesNotUndoANewerCsv() {
        val now = 1_800_000_000_000
        val server = arrayOf(""); val folderA = arrayOf(""); val folderB = arrayOf("")
        val a = Phone(server, folderA); val b = Phone(server, folderB); val c = Phone(server)
        fun all() { for (p in listOf(a, b, c)) p.sync() }
        a.open(sheet("https://a.example", "first", "3"), now); all(); all()
        c.open(sheet("https://b.example", "second", "5"), now + 5000); c.sync(); all(); all()
        for (p in listOf(a, b, c)) assertEquals(listOf<Any>("https://b.example", "second", 5), values(p.links, p.book))
        assertEquals("they agree and stop writing", 0, (1..3).sumOf { a.sync() + b.sync() + c.sync() })
    }

    @Test fun phonesAgreeEvenIfTheDatesAreEqual() {
        // an entry from a phone whose clock was ahead: both phones change it before they sync, and get the same date
        val base = ReviewBook(rates = mapOf("x" to RateEntry(9000, 1)))
        val phones = arrayOf(Reviews.setRate(base, "x", 4, 100), Reviews.setRate(base, "x", 2, 101))
        assertEquals(phones[0].rates["x"]!!.updated, phones[1].rates["x"]!!.updated)
        var server = Links.writeMine(emptyMap(), base); var sent = 0
        repeat(8) { n ->
            val r = Links.parseReviews(server)
            phones[n % 2] = Reviews.merge(phones[n % 2], r)
            if (phones[n % 2] != r) { server = Links.writeMine(emptyMap(), phones[n % 2]); sent++ }
        }
        assertEquals(4, phones[0].rate("x")); assertEquals(phones[0], phones[1])
        assertEquals(1, sent)
    }

    @Test fun editedListIsTheSameAfterReadingItAgain() {
        // moved from an older version: an app with only a note has «links removed»; so has one whose links were removed
        val old = Links.parseMine("""{"format": "AppShelf-links", "apps": {"both": {"updated": 5, "links": [], "note": "n"}}}""")
        assertEquals(mapOf("both" to LinkEntry(5, emptyList())), old)
        val s = ListEdit.apply(list, listOf(AppInfo("New", "new")), emptySet(), old, myReviews = book)
        assertEquals(s, ListFile.read(ListFile.write(s, Format.JSON)))
        val linked = list.copy(links = mapOf("both" to LinkEntry(4, listOf(link))))
        assertEquals("a newer removal still counts", emptyMap<String, LinkEntry>(), ListEdit.apply(linked, emptyList(), emptySet(), old).links)
        val same = ListEdit.apply(linked, emptyList(), emptySet(), mapOf("both" to LinkEntry(4, listOf(Link("https://b.example")))))
        assertEquals("with the same date the list stays as it is", linked.links, same.links)
    }

    // ---------- favourites ----------

    private val loved = book.copy(favorites = mapOf("both" to FavoriteEntry(30, true), "plain" to FavoriteEntry(31, true)))
    private val lovedList = list.copy(reviews = loved)

    @Test fun favoriteIsSetAndRemovedOnItsOwn() {
        val b = Reviews.setFavorite(book, listOf("rated"), true, 100)
        assertTrue(b.favorite("rated")); assertFalse(b.favorite("both"))
        assertEquals(book, b.copy(favorites = emptyMap()))
        val removed = Reviews.setFavorite(b, listOf("rated"), false, 200)
        assertFalse(removed.favorite("rated"))
        assertEquals("the date stays", mapOf("rated" to FavoriteEntry(200, false)), removed.favorites)
        assertEquals("an older list does not bring it back", removed, Reviews.merge(removed, b))
        assertEquals("and the other phone loses it", removed, Reviews.merge(b, removed))
        assertEquals(loved.favorites, Reviews.setRate(Reviews.setNote(loved, "both", "", 100), "both", 0, 100).favorites)
    }

    @Test fun severalFavoritesAtOnceKeepTheDatesOfThoseThatDoNotChange() {
        val b = Reviews.setFavorite(loved, listOf("both", "noted", "rated"), true, 100)
        assertEquals(loved.favorites + mapOf("noted" to FavoriteEntry(100, true), "rated" to FavoriteEntry(100, true)), b.favorites)
        assertSame(loved, Reviews.setFavorite(loved, listOf("both", "plain"), true, 100))
        assertSame("there was nothing to remove", loved, Reviews.setFavorite(loved, listOf("noted"), false, 100))
        assertEquals("the clock went back", FavoriteEntry(31, false), Reviews.setFavorite(loved, listOf("both"), false, 3).favorites["both"])
    }

    @Test fun filtersByFavorite() {
        fun pkgs(rates: Set<Int>, noted: Boolean) = apps.map { it.pkg }.filter { loved.matches(it, rates, noted, loved = true) }
        assertEquals(listOf("both", "plain"), pkgs(emptySet(), false))
        assertEquals(listOf("both"), pkgs(emptySet(), true))
        assertEquals(listOf("both"), pkgs(setOf(1, 4), false))
        assertEquals(emptyList<String>(), pkgs(setOf(1), false))
    }

    @Test fun jsonKeepsFavorites() {
        val json = ListFile.write(lovedList, Format.JSON)
        assertEquals(lovedList, ListFile.read(json))
        val saved = JSONObject(json).getJSONArray("apps")
        assertEquals(true, saved.getJSONObject(0).get("favorite"))
        assertEquals(30L, saved.getJSONObject(0).getLong("favoriteUpdated"))
        assertFalse(saved.getJSONObject(1).has("favorite") || saved.getJSONObject(1).has("favoriteUpdated"))
        val own = Reviews.setFavorite(loved, listOf("both"), false, 100)
        assertEquals("also a removed one in the phone's own file", own, Reviews.parse(Reviews.write(own)))
        val only = ReviewBook(favorites = loved.favorites)
        assertEquals("apps with nothing else", only, Reviews.parse(Reviews.write(only)))
    }

    @Test fun csvHasFavoritesInItsLastColumn() {
        val csv = ListFile.write(lovedList, Format.CSV)
        val rows = ListFile.csvRows(csv)
        assertEquals(listOf("note", "rate", "favorite"), rows[0].takeLast(3))
        assertEquals(listOf("true", "", "true", ""), rows.drop(1).map { it.last() })
        assertEquals(undated(loved), ListFile.read(csv).reviews)
        assertEquals("a spreadsheet writes it in capitals", undated(loved), ListFile.read(csv.replace("true", "TRUE")).reviews)
        assertEquals(Format.CSV, ListFile.ownFormat(csv))
        fun format(cell: String) = ListFile.ownFormat("package,favorite\r\nboth,$cell\r\n")
        for (s in listOf("", "true", "TRUE", "false")) assertEquals(s, Format.CSV, format(s))
        for (s in listOf("yes", "1", "x")) assertNull("of another program: $s", format(s))
    }

    @Test fun markdownHasAHeartBeforeTheName() {
        val md = ListFile.write(lovedList, Format.MARKDOWN)
        assertTrue(md, "| ❤️ Both | `both` |" in md)
        assertTrue(md, "| Noted | `noted` |" in md)
        assertEquals("nothing else changes", ListFile.write(list, Format.MARKDOWN), md.replace("❤️ ", ""))
    }

    @Test fun listsWithoutFavoritesStayAsTheyWere() {
        val removed = Reviews.setFavorite(loved, listOf("both", "plain"), false, 100).only(apps.mapTo(HashSet()) { it.pkg })
        assertEquals(book, removed)
        for (f in Format.entries) assertFalse("favorite" in ListFile.write(list.copy(reviews = removed), f))
        assertEquals("other apps are not in a list", setOf("plain"), loved.only(setOf("plain", "noted")).favorites.keys)
    }

    @Test fun editedListHasTheNewerFavorites() {
        val mine = ReviewBook(favorites = mapOf("both" to FavoriteEntry(40, false), "plain" to FavoriteEntry(5, false), "new" to FavoriteEntry(1, true), "elsewhere" to FavoriteEntry(50, true)))
        val s = ListEdit.apply(lovedList, listOf(AppInfo("New", "new")), emptySet(), emptyMap(), myReviews = mine)
        assertEquals(mapOf("plain" to FavoriteEntry(31, true), "new" to FavoriteEntry(1, true)), s.reviews.favorites)
        assertEquals(s, ListFile.read(ListFile.write(s, Format.JSON)))
        // cleared in a spreadsheet: the phone's own mark, set before the list was opened, does not come back
        val csv = ListFile.read("package,favorite\r\nx,true\r\ny,\r\n")
        val my = ReviewBook(favorites = mapOf("x" to FavoriteEntry(1000, false), "y" to FavoriteEntry(1000, true)))
        assertEquals(setOf("x"), ListEdit.apply(csv, emptyList(), emptySet(), emptyMap(), opened = 2000, myReviews = my).reviews.favorites.keys)
        assertEquals(mapOf("x" to FavoriteEntry(1_800_000_000, true)), Reviews.opened(csv.reviews, ReviewBook(), 1_800_000_000_000).favorites)
    }

    // ---------- links.json: shared by all phones on the server, also with older versions ----------

    /** Fields that the versions with ratings do not know, and those that 1.38.3 does not know. */
    private val unknownToRatings = listOf("favorite", "favoriteUpdated")
    private val unknownTo1383 = unknownToRatings + listOf("linksUpdated", "noteUpdated", "rate", "rateUpdated")

    /** What an older version leaves of links.json when it rewrites it: only the fields it knows. */
    private fun rewrittenByOlderVersion(text: String, unknown: List<String> = unknownTo1383) = JSONObject(text).apply {
        val all = getJSONObject("apps")
        for (pkg in all.keys().asSequence().toList()) for (field in unknown) all.getJSONObject(pkg).remove(field)
    }.toString()

    @Test fun favoritesSurviveAnOlderVersionOnTheServer() {
        for (unknown in listOf(unknownToRatings, unknownTo1383)) {
            val text = rewrittenByOlderVersion(Links.writeMine(links, loved), unknown)
            assertEquals("the file has none now", emptyMap<String, FavoriteEntry>(), Links.parseReviews(text).favorites)
            assertEquals(loved.favorites, Reviews.merge(loved, Links.parseReviews(text)).favorites)
        }
        val only = Links.writeMine(emptyMap(), ReviewBook(favorites = loved.favorites))
        assertEquals(loved.favorites, Links.parseReviews(only).favorites)
        assertEquals("a favourite is no reason to replace a note there", 0L, app(only, "both").getLong("updated"))
        assertEquals("and brings no links", emptyMap<String, LinkEntry>(), Links.parseMine(rewrittenByOlderVersion(only)))
    }

    @Test fun favoritesReachAnotherPhoneDespiteAnOlderVersionBetweenThem() {
        for (unknown in listOf(unknownToRatings, unknownTo1383)) {
            var server = ""
            val a = Phone(); val c = Phone()
            fun Phone.sync() {
                val r = Links.parseReviews(server)
                book = Reviews.merge(book, r)
                if (book != r) server = Links.writeMine(links, book)
            }
            fun older() { server = rewrittenByOlderVersion(server, unknown) }
            a.book = Reviews.setFavorite(a.book, listOf("x"), true, 100)
            a.sync(); older(); c.sync()
            assertFalse("lost on the way", c.book.favorite("x"))
            a.sync(); c.sync()
            assertTrue("but not for good", c.book.favorite("x"))
            a.book = Reviews.setFavorite(a.book, listOf("x"), false, 200)
            a.sync(); older(); c.sync(); a.sync(); c.sync()
            for (p in listOf(a, c)) assertEquals(mapOf("x" to FavoriteEntry(200, false)), p.book.favorites)
        }
    }

    private fun app(text: String, pkg: String) = JSONObject(text).getJSONObject("apps").getJSONObject(pkg)

    private val links = mapOf("both" to LinkEntry(5, listOf(link)), "plain" to LinkEntry(40, listOf(link)), "gone" to LinkEntry(9, emptyList()))

    @Test fun sharedFileKeepsLinksNotesAndRatings() {
        val b = Reviews.setRate(book, "plain", 0, 100).let { Reviews.setRate(it, "rated", 0, 100) }
        val text = Links.writeMine(links, b)
        assertEquals(links, Links.parseMine(text))
        assertEquals(b, Links.parseReviews(text))
        assertEquals("on the phone it has only the links", ReviewBook(), Links.parseReviews(Links.writeMine(links)))
    }

    @Test fun olderVersionsSeeAChangedNoteButNotARating() {
        val text = Links.writeMine(links, book)
        assertEquals("the note is newer than the links", 10L, app(text, "both").getLong("updated"))
        assertEquals("the links are the newest", 40L, app(text, "plain").getLong("updated"))
        assertEquals("a rating is no reason to replace a note there", 0L, app(text, "rated").getLong("updated"))
    }

    @Test fun ratingsSurviveAnOlderVersionOnTheServer() {
        val text = rewrittenByOlderVersion(Links.writeMine(links, book))
        assertEquals("the file has no ratings now", emptyMap<String, RateEntry>(), Links.parseReviews(text).rates)
        val b = Reviews.merge(book, Links.parseReviews(text))
        assertEquals(book.rates, b.rates)
        for (pkg in links.keys + book.notes.keys) assertEquals(book.note(pkg), b.note(pkg))
        assertEquals(links.getValue("both").links, Entry.merge(links, Links.parseMine(text)).getValue("both").links)
    }

    @Test fun olderVersionHasOneDateForLinksAndNote() {
        val text = """{"format": "AppShelf-links", "version": 1, "apps": {
            "both": {"updated": 50, "links": [{"url": "https://a.example"}], "note": "from the old phone"},
            "noted": {"updated": 60, "links": []},
            "plain": {"updated": 7, "links": [{"url": "https://a.example"}]}}}"""
        assertEquals(mapOf("both" to LinkEntry(50, listOf(link)), "noted" to LinkEntry(60, emptyList()), "plain" to LinkEntry(7, listOf(link))), Links.parseMine(text))
        val b = Reviews.merge(book, Links.parseReviews(text))
        assertEquals(NoteEntry(50, "from the old phone"), b.notes["both"])
        assertEquals("removed there", "", b.note("noted"))
        assertEquals(book.rates, b.rates)
    }

    // ---------- writing ----------

    @Test fun safeWriteReplacesTheFileAndKeepsADamagedOne() {
        val f = File(dir.root, "reviews.json")
        assertTrue(writeSafely(f, "1"))
        assertTrue(writeSafely(f, "2"))
        assertEquals("2", f.readText())
        assertTrue(writeSafely(f, "3", damaged = true))
        assertEquals("3", f.readText())
        assertEquals("2", File(dir.root, "reviews.json.damaged").readText())
        assertTrue("it has been moved aside, but the new one was not written", f.delete() && writeSafely(f, "4", damaged = true))
        assertEquals(setOf("reviews.json", "reviews.json.damaged"), dir.root.list()!!.toSet())
    }

    @Test fun failedWriteChangesNothing() {
        assertFalse(writeSafely(File(dir.root, "no such folder/reviews.json"), "1"))
        assertEquals(0, dir.root.list()!!.size)
    }
}
