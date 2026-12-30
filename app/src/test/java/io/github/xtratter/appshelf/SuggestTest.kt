package io.github.xtratter.appshelf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SuggestTest {
    @Test fun androidCategoriesByTheirNumbers() {
        // ApplicationInfo.CATEGORY_GAME … CATEGORY_ACCESSIBILITY
        val expected = listOf(Category.GAMES, Category.MUSIC, Category.VIDEO, Category.PHOTOS, Category.SOCIAL, Category.NEWS,
            Category.MAPS, Category.PRODUCTIVITY, Category.ACCESSIBILITY)
        assertEquals(expected, (0..8).map { Category.of(it, false) })
    }

    @Test fun noCategoryWithoutOneOrForANumberOfALaterAndroid() {
        assertNull(Category.of(-1, false))   // CATEGORY_UNDEFINED
        assertNull(Category.of(9, false))
        assertNull(Category.of(Int.MIN_VALUE, false))
    }

    @Test fun oldMarkOfAGameCountsOnlyWithoutACategory() {
        assertEquals(Category.GAMES, Category.of(-1, true))
        assertEquals(Category.MUSIC, Category.of(1, true))
        assertEquals(Category.GAMES, Category.of(9, true))
    }

    @Test fun idsAreUniqueAndLeadBack() {
        assertEquals(Category.entries.size, Category.entries.map { it.id }.toSet().size)
        for (c in Category.entries) assertEquals(c, Category.byId(c.id))
        assertNull(Category.byId(""))
        assertNull(Category.byId("Games"))   // ids are exact; a name on the screen is not an id
        assertNull(Category.byId("robots"))
    }

    // ---------- suggestions ----------

    /** Games, Music, Video… */
    private val names = Category.entries.associateWith { c -> c.id.replaceFirstChar { it.uppercase() } }
    private val russian = mapOf(Category.GAMES to "Игры", Category.MUSIC to "Музыка", Category.SOCIAL to "Общение")

    private fun app(pkg: String, category: Category?) = AppInfo(pkg, pkg, category = category)

    private val apps = listOf(app("chess", Category.GAMES), app("go", Category.GAMES), app("radio", Category.MUSIC),
        app("mail", Category.SOCIAL), app("calc", null))

    private fun suggest(book: TagBook, list: List<AppInfo> = apps, n: Map<Category, String> = names) = Suggest.of(book, list, n, random = Random(1))

    private fun List<Suggestion>.short() = map { it.tag.name to it.apps.map { a -> a.pkg } }

    private fun TagBook.names(pkg: String) = of(pkg).map { it.name }

    @Test fun suggestsATagForEveryCategoryInTheOrderOfTheTagList() {
        val found = suggest(TagBook())
        assertEquals(listOf("Games" to listOf("chess", "go"), "Music" to listOf("radio"), "Social" to listOf("mail")), found.short())
        assertTrue(found.all { it.new && it.tag.category == it.category })
        assertEquals("every new tag has its own colour", 3, found.map { it.tag.color }.toSet().size)
        assertTrue(found.all { it.tag.color in Tags.PALETTE })
        assertEquals(emptyList<Suggestion>(), suggest(TagBook(), listOf(app("calc", null))))
    }

    @Test fun newTagsDoNotTakeAColourThatIsInUse() {
        val book = TagBook(Tags.PALETTE.drop(2).mapIndexed { i, c -> Tag("t$i", c) })
        assertEquals(Tags.PALETTE.take(2).toSet(), suggest(book, apps.take(3)).map { it.tag.color }.toSet())
    }

    @Test fun appsWithTagsAreNeverSuggested() {
        val book = Tags.change(Tags.put(TagBook(), null, "Work", 1, 5), setOf("chess", "radio"), setOf("Work"), emptySet(), 5)
        val found = suggest(book)
        assertEquals(listOf("Games" to listOf("go"), "Social" to listOf("mail")), found.short())
        val after = Suggest.apply(book, found, 100)
        assertEquals(book.apps["chess"], after.apps["chess"])
        assertEquals(book.apps["radio"], after.apps["radio"])
        assertNull("no Music tag: its only app has a tag", after.find("Music"))
        // an app whose tags were all removed has an entry, but no tags: it is suggested again
        val cleared = Tags.change(book, setOf("chess"), emptySet(), setOf("Work"), 6)
        assertEquals(listOf("chess", "go"), suggest(cleared).first().apps.map { it.pkg })
    }

    @Test fun nothingChangesBeforeApplyAndThenAllAtOnce() {
        val book = TagBook()
        val found = suggest(book)
        assertEquals(TagBook(), book)
        val after = Suggest.apply(book, found, 100)
        assertEquals(listOf("Games", "Music", "Social"), after.tags.map { it.name })
        assertEquals(found.map { it.tag }, after.tags)   // the colours that were shown, and the categories
        assertEquals("a guess has no date", TagEntry(0, listOf("Games")), after.apps["go"])
        assertEquals(TagEntry(0, listOf("Social")), after.apps["mail"])
        assertNull(after.apps["calc"])
        assertEquals("nothing is left to suggest", emptyList<Suggestion>(), suggest(after))
    }

    @Test fun tagsGivenByHandWinOverSuggestedOnes() {
        // the old phone: «Office» was put on the mail app long ago; on the new one all suggestions were added first
        val old = Tags.change(Tags.put(TagBook(), null, "Office", 1, 5), setOf("mail"), setOf("Office"), emptySet(), 5)
        val new = Suggest.apply(TagBook(), suggest(TagBook()), 100)
        assertEquals(listOf("Office"), Tags.load(new, old.apps).names("mail"))
        assertEquals("the others stay", listOf("Games"), Tags.load(new, old.apps).names("chess"))
        assertEquals("and the other way round", listOf("Office"), Tags.load(old, new.apps).names("mail"))
        assertEquals("an app without tags there gets the suggested one", listOf("Games"), Tags.load(old, new.apps).names("chess"))
        // tags from a CSV have no date either: the list opened later wins
        assertEquals(listOf("Office"), Tags.load(new, mapOf("mail" to TagEntry(0, listOf("Office")))).names("mail"))
        // what the user changes later is by hand
        val changed = Tags.change(new, setOf("mail"), setOf("Games"), setOf("Social"), 200)
        assertEquals(listOf("Games"), Tags.load(changed, old.apps).names("mail"))
        // so is a tag ticked for one app
        val one = Suggest.apply(TagBook(), suggest(TagBook()).filter { it.category == Category.SOCIAL }, 100, untagged = false)
        assertEquals(TagEntry(100, listOf("Social")), one.apps["mail"])
    }

    @Test fun suggestedTagDoesNotLoseToTheListFromBeforeTheTagsWereRemoved() {
        val old = Tags.change(Tags.put(TagBook(), null, "Office", 1, 5), setOf("mail"), setOf("Office"), emptySet(), 5)
        val removed = Tags.change(old, setOf("mail"), emptySet(), setOf("Office"), 50)
        val after = Suggest.apply(removed, suggest(removed), 100)
        assertEquals(TagEntry(51, listOf("Social")), after.apps["mail"])
        assertEquals(listOf("Social"), Tags.load(after, old.apps).names("mail"))
    }

    @Test fun untickedAppsAndEmptySuggestionsChangeNothing() {
        val found = suggest(TagBook())
        val chosen = listOf(found[0].copy(apps = found[0].apps.drop(1)), found[1].copy(apps = emptyList()), found[2])
        val after = Suggest.apply(TagBook(), chosen, 100)
        assertEquals(listOf("Games", "Social"), after.tags.map { it.name })
        assertEquals(setOf("go", "mail"), after.apps.keys)
        val book = TagBook()
        assertSame(book, Suggest.apply(book, found.map { it.copy(apps = emptyList()) }, 100))
        assertSame(book, Suggest.apply(book, emptyList(), 100))
    }

    @Test fun tagWithTheSameNameIsUsedAndBecomesTheOneForTheCategory() {
        val book = Tags.put(TagBook(), null, "games", 7, 5)
        val found = suggest(book)
        assertFalse(found.first().new)
        assertEquals(Tag("games", 7), found.first().tag)
        val after = Suggest.apply(book, found, 100)
        assertEquals(listOf(Tag("games", 7, Category.GAMES)), after.tags.filter { Tags.same(it.name, "Games") })
        assertEquals(listOf("games"), after.apps.getValue("chess").tags)
    }

    @Test fun renamedTagIsStillSuggestedAlsoInAnotherLanguage() {
        val first = Suggest.apply(TagBook(), suggest(TagBook()), 100)
        val renamed = Tags.put(first, "Social", "Chat", first.find("Social")!!.color, 200)
        assertEquals(Category.SOCIAL, renamed.find("Chat")!!.category)
        val more = listOf(app("sms", Category.SOCIAL), app("drums", Category.MUSIC))
        for (n in listOf(names, russian)) {
            val found = suggest(renamed, more, n)
            assertEquals(listOf("Chat" to listOf("sms"), "Music" to listOf("drums")), found.short())
            assertTrue(found.none { it.new })
            val after = Suggest.apply(renamed, found, 300)
            assertEquals(renamed.tags, after.tags)
            assertEquals(listOf("Chat"), after.names("sms"))
        }
        // without the tags, the names of the language are used
        assertEquals(listOf("Музыка", "Общение"), suggest(TagBook(), more, russian).map { it.tag.name })
        assertEquals("no name, no suggestion", emptyList<Suggestion>(), suggest(TagBook(), more, emptyMap()))
    }

    @Test fun deletedTagIsSuggestedAnew() {
        val first = Suggest.apply(TagBook(), suggest(TagBook()), 100)
        val found = suggest(Tags.delete(first, "Games", 200))
        assertEquals(listOf("Games" to listOf("chess", "go")), found.short())
        assertTrue(found.single().new)
    }

    @Test fun appThatGotATagInTheMeantimeIsLeftAlone() {
        val found = suggest(TagBook())
        val meanwhile = Tags.change(Tags.put(TagBook(), null, "Work", 1, 5), setOf("go", "radio"), setOf("Work"), emptySet(), 5)
        val after = Suggest.apply(meanwhile, found, 100)
        assertEquals(listOf("Work"), after.names("go"))
        assertEquals(listOf("Games"), after.names("chess"))
        assertNull(after.find("Music"))
        // for one app that the user ticked the tag for, the other tags do not matter
        val one = Suggest.apply(meanwhile, found.filter { it.category == Category.MUSIC }, 100, untagged = false)
        assertEquals(listOf("Music", "Work"), one.names("radio"))
    }

    @Test fun colourTakenInTheMeantimeIsNotUsedTwice() {
        val found = suggest(TagBook(), apps.take(1))
        val meanwhile = Tags.put(TagBook(), null, "Work", found.single().tag.color, 5)
        val after = Suggest.apply(meanwhile, found, 100, random = Random(2))
        assertEquals(2, after.tags.map { it.color }.toSet().size)
    }

    @Test fun tagOfAnotherCategoryWithTheNameIsUsedButKeepsItsOwn() {
        val book = TagBook(listOf(Tag("Video", 3, Category.MUSIC)))
        val list = listOf(app("radio", Category.MUSIC), app("film", Category.VIDEO))
        val found = suggest(book, list)
        assertEquals(listOf("Video" to listOf("radio"), "Video" to listOf("film")), found.short())
        val after = Suggest.apply(book, found, 100)
        assertEquals(book.tags, after.tags)
        assertEquals(setOf("radio", "film"), after.withAny(listOf("Video")))
    }

    @Test fun suggestionForOneAppDoesNotDependOnItsTags() {
        val book = Tags.change(Tags.put(TagBook(), null, "Work", 1, 5), setOf("chess"), setOf("Work"), emptySet(), 5)
        val s = Suggest.forApp(book, apps[0], names)!!
        assertTrue(s.new)
        assertEquals("Games", s.tag.name)
        assertFalse(s.tag.color == 1)
        assertNull(Suggest.forApp(book, apps.last(), names))
        val has = Suggest.apply(book, listOf(s), 100, untagged = false)
        assertEquals(listOf("Games", "Work"), has.names("chess"))
        assertFalse(Suggest.forApp(has, apps[1], names)!!.new)
    }

    @Test fun firstSourceThatKnowsAnAppDecides() {
        val catalog = mapOf("chess" to Category.EDUCATION)
        val kind = Suggest.first({ catalog[it.pkg] }, PlayCategory.kind(mapOf("chess" to "GAME_BOARD", "radio" to "TOOLS")))
        assertEquals(Category.EDUCATION, kind(apps[0]))
        assertEquals("Play before Android", Category.TOOLS, kind(apps[2]))
        assertEquals("Android when nobody else knows", Category.SOCIAL, kind(apps[3]))
        assertNull(kind(apps[4]))
        assertNull(Suggest.first()(apps[0]))
    }

    @Test fun kindOfAnAppByItsTagsForTheCatalog() {
        val book = Suggest.apply(TagBook(), suggest(TagBook()), 100)
        assertEquals(Category.GAMES, book.category("chess"))
        assertNull(book.category("calc"))
        val more = Tags.change(Tags.put(book, null, "Aaa", 1, 5), setOf("chess", "calc"), setOf("Aaa"), emptySet(), 200)
        assertEquals("a tag without a category says nothing", Category.GAMES, more.category("chess"))
        assertNull(more.category("calc"))
    }

    @Test fun anotherSourceOfCategoriesNeedsNoOtherRules() {
        val known = mapOf("calc" to Category.PRODUCTIVITY)
        val found = Suggest.of(TagBook(), apps, names, { known[it.pkg] ?: it.category }, Random(1))
        assertEquals(listOf("calc"), found.single { it.category == Category.PRODUCTIVITY }.apps.map { it.pkg })
    }
}
