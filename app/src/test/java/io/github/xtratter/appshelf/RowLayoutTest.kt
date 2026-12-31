package io.github.xtratter.appshelf

import io.github.xtratter.appshelf.RowLayout.Place
import org.junit.Assert.assertEquals
import org.junit.Test

class RowLayoutTest {
    /** Tags 5 apart, at least 20 wide or as wide as they want; «+N» is 10 wide. */
    private fun tags(vararg wanted: Int, start: Int = 50, end: Int = 200, room: Int = 250, lines: Int = 1) =
        RowLayout.tags(wanted.map { it.toFloat() }, start.toFloat(), end.toFloat(), room.toFloat(), lines, 5f, 20f, { 10f })
    private fun place(line: Int, left: Int, width: Int) = Place(line, left.toFloat(), width.toFloat())
    private fun columns(vararg widths: Int, room: Int, most: Int = 40) =
        RowLayout.columns(widths.map { it.toFloat() }, 10f, most.toFloat(), room.toFloat()).map { it.toInt() }

    @Test fun oneLineTakesWhatFits() {
        assertEquals(emptyList<Place>(), tags())
        assertEquals(listOf(place(0, 50, 60), place(0, 115, 85)), tags(60, 85))
    }

    @Test fun theLastTagOfTheLineIsMadeNarrower() {
        assertEquals(listOf(place(0, 50, 60), place(0, 115, 85)), tags(60, 100))
        // with others after it there must be room for «+N»
        assertEquals(listOf(place(0, 50, 60), place(0, 115, 70)), tags(60, 100, 30))
    }

    @Test fun theNextTagStartsWhereTheCutOneReallyEnds() {
        val places = RowLayout.tags(listOf(60f, 100f, 12f), 50f, 200f, 250f, 1, 5f, 20f, { 10f }) { i, free -> free - 7 - i }
        assertEquals(listOf(place(0, 50, 60), place(0, 115, 62), place(0, 182, 12)), places)
    }

    @Test fun whatDoesNotFitIsLeftOut() {
        assertEquals(listOf(place(0, 50, 130)), tags(130, 30))
        assertEquals(emptyList<Place>(), tags(60, start = 190))
        // a tag that wants less than the least width is not made narrower at all
        assertEquals(listOf(place(0, 50, 130), place(0, 185, 15)), tags(130, 15))
        assertEquals(listOf(place(0, 50, 130)), tags(130, 16))
    }

    @Test fun furtherLinesHaveTheWholeWidth() {
        assertEquals(listOf(place(0, 50, 100), place(1, 0, 120), place(1, 125, 125), place(2, 0, 30)), tags(100, 120, 125, 30, lines = 3))
        // there is no room at all next to the source and the marks
        assertEquals(listOf(place(1, 0, 60)), tags(60, start = 190, lines = 3))
    }

    @Test fun onlyTheLastLineShortens() {
        assertEquals(listOf(place(0, 50, 100), place(1, 0, 200), place(2, 0, 200), place(2, 205, 45)), tags(100, 200, 200, 100, lines = 3))
        assertEquals(listOf(place(0, 50, 100), place(1, 0, 200), place(2, 0, 200), place(2, 205, 30)), tags(100, 200, 200, 100, 100, lines = 3))
        assertEquals(listOf(place(1, 0, 250), place(2, 0, 100)), tags(300, 100, lines = 3))   // wider than any line
    }

    @Test fun columnsShareTheSpareRoom() {
        assertEquals(listOf(0, 70, 160, 250), columns(50, 70, 70, 40, room = 290))
        assertEquals(listOf(0, 60, 140, 220), columns(50, 70, 70, 40, room = 260))   // just enough
        assertEquals(listOf(0, 90, 200, 310), columns(50, 70, 70, 40, room = 900))   // not across a whole wide screen
    }

    @Test fun twoColumnsOrOneIfThereIsLittleRoom() {
        assertEquals(listOf(0, 134), columns(50, 70, 70, 40, room = 259))
        assertEquals(listOf(0, 80), columns(50, 70, 70, 40, room = 150))
        assertEquals(listOf(0), columns(50, 70, 70, 40, room = 149))
    }

    @Test fun fewFacts() {
        assertEquals(emptyList<Int>(), columns(room = 100))
        assertEquals(listOf(0), columns(50, room = 100))
        assertEquals(listOf(0, 60), columns(50, 40, room = 100))
        assertEquals(listOf(0), columns(150, room = 100))
    }
}
