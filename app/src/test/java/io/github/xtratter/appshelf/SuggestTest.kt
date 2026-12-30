package io.github.xtratter.appshelf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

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
        assertNull(Category.byId("finance"))
    }
}
