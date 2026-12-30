package io.github.xtratter.appshelf

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayTest {
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    // ---------- protocol buffers; the first four tests are from Zero Apps ----------

    /** The example values of the protocol buffer documentation. */
    @Test fun writesTheStandardEncoding() {
        assertArrayEquals(bytes(0x08, 0x96, 0x01), ProtoWriter().number(1, 150).bytes())
        val text = bytes(0x12, 0x07, 0x74, 0x65, 0x73, 0x74, 0x69, 0x6e, 0x67)
        assertArrayEquals(text, ProtoWriter().text(2, "testing").bytes())
    }

    @Test fun readsWhatItWrites() {
        val inner = ProtoWriter().text(1, "a").number(2, -5L)
        val message = ProtoMessage(ProtoWriter().number(3, Long.MIN_VALUE).message(4, inner).message(4, inner).flag(5, true).bytes())
        assertEquals(Long.MIN_VALUE, message.number(3))
        assertEquals(2, message.messages(4).size)
        assertEquals(-5L, message.message(4)!!.number(2))
        assertTrue(message.flag(5))
        assertEquals("", message.text(9))
        assertEquals(listOf(3, 4, 5), message.numbers())
    }

    @Test fun skipsGroupsAndReadsFixedNumbers() {
        // group 2 { field 3 = 1 }, then field 7 as fixed64 = 1
        val data = bytes(0x13, 0x18, 0x01, 0x14, 0x39, 1, 0, 0, 0, 0, 0, 0, 0)
        assertEquals(1L, ProtoMessage(data).number(7))
    }

    @Test fun rejectsACutOffReply() {
        assertThrows(ProtoException::class.java) { ProtoMessage(bytes(0x12, 0x07, 0x74)) }
    }

    // ---------- replies ----------

    /** A document as Play sends it now: the category is in the annotations. [old] — as it was once, in the details of the app. */
    private fun document(pkg: String, category: String? = null, type: String? = null, details: Boolean = true, old: Boolean = false): ProtoWriter {
        val app = ProtoWriter().text(1, "Maker")
        val info = ProtoWriter()
        if (category != null) if (old) app.text(7, category) else info.text(2, category)
        if (type != null) if (old) app.text(18, type) else info.text(1, type)
        val d = ProtoWriter().text(1, pkg).text(5, "Title of $pkg")
        if (!details) return d
        d.message(13, ProtoWriter().message(1, app))
        return if (old || (category == null && type == null)) d else d.message(15, ProtoWriter().text(18, "https://policy").message(53, info))
    }

    /** A reply about one app; null — without a document. */
    private fun reply(d: ProtoWriter?) = ProtoWriter().message(1, ProtoWriter().message(2, ProtoWriter().apply { if (d != null) message(4, d) })).bytes()

    private fun single(d: ProtoWriter?) = PlayCategory.single(PlayCategory.payload(reply(d)))

    @Test fun readsTheCategoryAlsoWhereOlderRepliesHadIt() {
        assertEquals("TOOLS", single(document("com.tool", "TOOLS", "APPLICATION")))
        assertEquals("GAME_PUZZLE", single(document("com.puzzle", "GAME_PUZZLE", "GAME")))
        assertEquals("only the type is known", "GAME", single(document("com.game", type = "GAME")))
        assertEquals("", single(document("com.plain", type = "APPLICATION")))
        assertEquals("", single(document("com.bare", details = false)))
        assertEquals("TOOLS", single(document("com.tool", "TOOLS", "APPLICATION", old = true)))
        assertEquals("GAME", single(document("com.old", type = "GAME", old = true)))
    }

    @Test fun readsTheCategoryOfOneApp() {
        assertEquals("FINANCE", PlayCategory.single(PlayCategory.payload(reply(document("com.bank", "FINANCE")))))
        assertEquals("", PlayCategory.single(PlayCategory.payload(reply(document("com.bank")))))
        assertNull(PlayCategory.single(PlayCategory.payload(reply(null))))
        // the first of several, and blanks do not count
        val two = ProtoWriter().text(1, "p").message(13, ProtoWriter().message(1, ProtoWriter().text(7, " ").text(7, "WEATHER").text(7, "TOOLS")))
        assertEquals("WEATHER", PlayCategory.single(PlayCategory.payload(reply(two))))
        // the annotations come before the details of the app
        val both = two.message(15, ProtoWriter().message(53, ProtoWriter().text(1, "APPLICATION").text(2, "FINANCE")))
        assertEquals("FINANCE", PlayCategory.single(PlayCategory.payload(reply(both))))
    }

    @Test fun errorOfTheServerAndEmptyReply() {
        val error = ProtoWriter().message(2, ProtoWriter().text(2, "Item not found")).bytes()
        val e = assertThrows(PlayException::class.java) { PlayCategory.payload(error) }
        assertEquals("Item not found", e.message)
        assertEquals(PlayException.Kind.SERVER, e.kind)
        assertEquals("Item not found", PlayCategory.serverMessage(error))
        assertEquals("", PlayCategory.serverMessage(bytes(0x12, 0x07, 0x74)))
        assertEquals(PlayException.Kind.EMPTY, assertThrows(PlayException::class.java) { PlayCategory.payload(ByteArray(0)) }.kind)
    }

    @Test fun logLineShowsWhereIdsAreInAReply() {
        assertEquals("payload [2], document [1, 5, 13, 15], app [1], annotations [18, 53], ids [2.4.15.53.2=TOOLS, 2.4.15.53.1=APPLICATION]",
            PlayCategory.shape(PlayCategory.payload(reply(document("com.app", "TOOLS", "APPLICATION")))))
        assertEquals("payload [2], document none, app none, annotations none, ids []", PlayCategory.shape(PlayCategory.payload(reply(null))))
    }

    /** A document that has its category where nobody expects it: as an id, inside an address, or as an English name. */
    private fun odd(pkg: String, text: String?) = ProtoWriter().text(1, pkg).text(5, "Tools").text(6, "Finance").text(7, "A game. PUZZLE and TOOLS")
        .message(13, ProtoWriter().message(1, ProtoWriter().text(1, "Maker")))
        .message(48, ProtoWriter().number(1, 7).message(3, ProtoWriter().apply { if (text != null) text(2, text) }).text(9, "https://example.org/about"))

    private fun read(w: ProtoWriter) = ProtoMessage(w.bytes())

    @Test fun findsTheCategoryWhereverTheReplyHasIt() {
        assertEquals("TOOLS", PlayCategory.named("TOOLS"))
        assertEquals("GAME_PUZZLE", PlayCategory.named(" GAME_PUZZLE "))
        assertEquals("FINANCE", PlayCategory.named("https://play.google.com/store/apps/category/FINANCE?hl=en"))
        assertEquals("GAME_ROLE_PLAYING", PlayCategory.named("browse?cat=GAME_ROLE_PLAYING&c=3"))
        assertEquals("MAPS_AND_NAVIGATION", PlayCategory.named("Maps & Navigation"))
        assertEquals("GAME_PUZZLE", PlayCategory.named("puzzle"))
        assertEquals("a name in capitals is not an id", "GAME_MUSIC", PlayCategory.named("MUSIC"))
        for (other in listOf("", "HUF", "DETAILS_PAGE", "Tools for everybody", "com.tools.app", "TOOLSET", "MY_TOOLS", "x".repeat(400) + " TOOLS"))
            assertNull(other, PlayCategory.named(other))
        // the name of the app, its maker and its description are not looked at, although they name categories here
        assertEquals(listOf("48.3.2" to "WEATHER"), PlayCategory.places(read(odd("a", "WEATHER"))))
        assertEquals(emptyList<Pair<String, String>>(), PlayCategory.places(read(odd("a", null))))
    }

    /** A document of 2026: the English name and the id stand side by side in the details of the app. */
    private fun doc2026(name: String?, id: String?, type: String? = null) = ProtoWriter().text(1, "p").text(5, "Tools").message(13, ProtoWriter().message(1,
        ProtoWriter().text(1, "Maker").apply { if (type != null) text(18, type) }
            .message(66, ProtoWriter().message(9, ProtoWriter().message(1, ProtoWriter().apply { if (name != null) text(1, name); if (id != null) text(3, id) })))))

    @Test fun readsTheCategoryWhereAPlayStoreOf2026HasIt() {
        assertEquals("SHOPPING", single(doc2026("Shopping", null)))
        assertEquals("TRAVEL_AND_LOCAL", single(doc2026(null, "TRAVEL_AND_LOCAL")))
        assertEquals("a name that is not known yet is kept", "Smart Home", single(doc2026("Smart Home", null)))
        assertEquals("", single(doc2026(null, null)))
    }

    @Test fun idCountsMoreThanTheNameBesideIt() {
        // «Sports» is the name of a category of apps and of one of games
        assertEquals("GAME_SPORTS", single(doc2026("Sports", "GAME_SPORTS")))
        assertEquals("SPORTS", single(doc2026("Sports", "SPORTS")))
        assertEquals("GAME_SPORTS", single(doc2026("Sports", null, "GAME")))
        assertEquals("SPORTS", single(doc2026("Sports", null)))
        // an unknown name hides neither a known id nor that it is a game
        assertEquals("HOUSE_AND_HOME", single(doc2026("Smart Home", "HOUSE_AND_HOME")))
        assertEquals("GAME", single(doc2026("Match three", null, "GAME")))
        // with only the name, Android may still know that it is a game
        val kind = PlayCategory.kind(mapOf("ball" to "SPORTS", "scores" to "SPORTS", "learn" to "EDUCATION"))
        assertEquals(Category.GAMES, kind(app("ball", "", Category.GAMES)))
        assertEquals(Category.SPORTS, kind(app("scores", "", Category.NEWS)))
        assertEquals("Play is finer otherwise", Category.EDUCATION, kind(app("learn", "", Category.GAMES)))
    }

    @Test fun findsThePlaceOfACategoryThatIsKnown() {
        val doc = read(odd("a", "category/TOOLS").text(60, "Finance"))
        assertEquals("48.3.2", PlayCategory.placeOf(doc, "TOOLS"))
        assertEquals("60", PlayCategory.placeOf(doc, "FINANCE"))
        assertNull(PlayCategory.placeOf(doc, "WEATHER"))
        assertEquals("the shorter one", "50", PlayCategory.placeOf(read(odd("a", "TOOLS").text(50, "TOOLS")), "TOOLS"))
        assertEquals("", PlayCategory.categoryOf(read(odd("a", "TOOLS"))))
        assertEquals("TOOLS", PlayCategory.categoryOf(read(odd("a", "TOOLS")), "48.3.2"))
        assertEquals("an address is not a name", "", PlayCategory.categoryOf(read(odd("a", null)), "48.9"))
    }

    @Test fun onlyAKnownCategoryShowsThatTheReplyWasReadRight() {
        for (yes in listOf("TOOLS", "GAME_PUZZLE", "FAMILY")) assertTrue(yes, PlayCategory.certain(yes))
        for (no in listOf("", "GAME", "Smart Home", "Contains ads", "ROBOTS")) assertFalse(no, PlayCategory.certain(no))
        assertNull(PlayCategory.map("Smart Home"))
        assertEquals(Category.SHOPPING, PlayCategory.map("Shopping"))
        assertEquals(Category.GAMES, PlayCategory.map("Role Playing"))
    }

    @Test fun waitsLongerEachTimeAndGivesUpAfterAFewTries() {
        assertTrue(PlayCategory.limited(429))
        assertTrue(PlayCategory.limited(503))
        for (code in listOf(200, 401, 403, 404, 500, 502)) assertFalse("$code", PlayCategory.limited(code))
        assertEquals(listOf(5, 15, 45, null), (0..3).map { PlayCategory.wait(it, 0) })
        // what the server asks for counts if it is more, but not without end
        assertEquals(30, PlayCategory.wait(0, 30))
        assertEquals(15, PlayCategory.wait(1, 2))
        assertEquals(120, PlayCategory.wait(2, 120))
        assertNull("an hour is not waited for", PlayCategory.wait(0, 3600))
        assertNull(PlayCategory.wait(7, 1))
        assertEquals(30, PlayCategory.retryAfter(" 30 "))
        for (other in listOf(null, "", "soon", "Wed, 21 Oct 2026 07:28:00 GMT", "-5")) assertEquals(0, PlayCategory.retryAfter(other))
        assertEquals(60, PlayException("x", 429, retryAfter = 60).retryAfter)
    }

    // ---------- categories ----------

    @Test fun everyKindOfGameIsAGame() {
        for (id in listOf("GAME", "GAME_PUZZLE", "GAME_ROLE_PLAYING", "GAME_SOMETHING_NEW")) assertEquals(Category.GAMES, PlayCategory.map(id))
        assertNull(PlayCategory.map("GAMEPAD_TOOLS"))
    }

    @Test fun categoriesOfPlayAreMappedOrLeftOutOnPurpose() {
        // the categories of apps in the Play Store
        val play = listOf("ART_AND_DESIGN", "AUTO_AND_VEHICLES", "BEAUTY", "BOOKS_AND_REFERENCE", "BUSINESS", "COMICS", "COMMUNICATION",
            "DATING", "EDUCATION", "ENTERTAINMENT", "EVENTS", "FINANCE", "FOOD_AND_DRINK", "HEALTH_AND_FITNESS", "HOUSE_AND_HOME",
            "LIBRARIES_AND_DEMO", "LIFESTYLE", "MAPS_AND_NAVIGATION", "MEDICAL", "MUSIC_AND_AUDIO", "NEWS_AND_MAGAZINES", "PARENTING",
            "PERSONALIZATION", "PHOTOGRAPHY", "PRODUCTIVITY", "SHOPPING", "SOCIAL", "SPORTS", "TOOLS", "TRAVEL_AND_LOCAL",
            "VIDEO_PLAYERS", "WEATHER", "ANDROID_WEAR", "WATCH_FACE", "FAMILY")
        assertEquals(play.toSet(), PlayCategory.KNOWN)
        for (id in play) assertEquals(id, id in PlayCategory.NONE, PlayCategory.map(id) == null)
        assertEquals(Category.TOOLS, PlayCategory.map("TOOLS"))
        assertEquals(Category.SOCIAL, PlayCategory.map("COMMUNICATION"))
        assertNull("a category that Play adds later", PlayCategory.map("ROBOTS"))
        assertNull(PlayCategory.map(""))
        // every category of ours can come from Play, except the one only Android has and those of the table of F-Droid
        val reached = play.mapNotNull { PlayCategory.map(it) }.toSet() + Category.GAMES
        val others = setOf(Category.ACCESSIBILITY, Category.SECURITY, Category.DEVELOPMENT, Category.INTERNET, Category.MEDIA)
        assertEquals(Category.entries.toSet() - others, reached)
    }

    // ---------- answers ----------

    @Test fun answersRoundTrip() {
        val answers = mapOf("com.tool" to "TOOLS", "com.gone" to "", "a.game" to "GAME_PUZZLE")
        assertEquals(answers, PlayCategory.parse(PlayCategory.write(answers)))
        // in files of earlier versions «nothing» is not trusted: those apps are asked about again
        for (v in 1..2) {
            val earlier = PlayCategory.write(answers).replace("\"version\": 3", "\"version\": $v")
            assertTrue("\"version\": $v" in earlier)
            assertEquals(answers.filterValues { it.isNotEmpty() }, PlayCategory.parse(earlier))
        }
        assertEquals(emptyMap<String, String>(), PlayCategory.parse(""))
        assertEquals(emptyMap<String, String>(), PlayCategory.parse(PlayCategory.write(emptyMap())))
        assertThrows(IllegalArgumentException::class.java) { PlayCategory.parse("""{"apps": {}}""") }
    }

    private fun app(pkg: String, installer: String, category: Category? = null) = AppInfo(pkg, pkg, installer = installer, category = category)

    @Test fun onlyUntaggedAppsFromPlayWithoutAnAnswerAreAskedAbout() {
        val play = "com.android.vending"
        val apps = listOf(app("a", play), app("b", play), app("c", play), app("d", "org.fdroid.fdroid"), app("e", ""), app("f", "com.aurora.store"))
        val book = Tags.change(Tags.put(TagBook(), null, "Work", 1, 5), setOf("b"), setOf("Work"), emptySet(), 5)
        assertEquals(listOf("a"), PlayCategory.askable(apps, book, mapOf("c" to "")).map { it.pkg })
        assertEquals(listOf("a", "c"), PlayCategory.askable(apps, book, emptyMap()).map { it.pkg })
    }

    @Test fun answerOfPlayComesBeforeTheCategoryOfAndroid() {
        val kind = PlayCategory.kind(mapOf("a" to "TOOLS", "b" to "", "c" to "ROBOTS", "d" to "GAME_CARD"))
        assertEquals(Category.TOOLS, kind(app("a", "", Category.PRODUCTIVITY)))
        assertEquals("Play has nothing: what Android says", Category.PRODUCTIVITY, kind(app("b", "", Category.PRODUCTIVITY)))
        assertEquals(Category.MUSIC, kind(app("c", "", Category.MUSIC)))
        assertEquals(Category.GAMES, kind(app("d", "")))
        assertNull(kind(app("x", "")))
        // the suggestions follow it
        val names = Category.entries.associateWith { it.id }
        val found = Suggest.of(TagBook(), listOf(app("a", "", Category.PRODUCTIVITY), app("b", "", Category.PRODUCTIVITY)), names, kind)
        assertEquals(listOf("productivity" to listOf("b"), "tools" to listOf("a")), found.map { it.tag.name to it.apps.map { a -> a.pkg } })
    }
}
