package io.github.xtratter.appshelf

/** Where the tags and the facts of a list row stand. No Android dependencies, covered by unit tests. */
object RowLayout {
    /** A tag: its [line] (0 — the one of the source), its [left] edge and the [width] it gets. */
    data class Place(val line: Int, val left: Float, val width: Float)

    /**
     * Places for tags that want to be [wanted] wide, [gap] apart, on up to [lines] lines. The first line has room from [start], after
     * the source, to [end], before the marks; the others from 0 to [room]. A tag without room goes to the next line. On the last line it
     * is made narrower, but not below [least]; if even that does not fit, it and those after it are left out: the result is
     * shorter then, and the space of «+N», which is [more] (N) wide, is kept free for them.
     * [cut] — how wide the tag of an index really gets when its text is cut for a free width: whole letters do not fill all of it.
     */
    fun tags(wanted: List<Float>, start: Float, end: Float, room: Float, lines: Int, gap: Float, least: Float, more: (Int) -> Float,
             cut: (Int, Float) -> Float = { _, free -> free }): List<Place> {
        val out = ArrayList<Place>()
        var line = 0
        var left = start
        for ((i, w) in wanted.withIndex()) {
            if (line < lines - 1 && w > (if (line == 0) end else room) - left) { line++; left = 0f }
            val rest = if (line == lines - 1 && i < wanted.lastIndex) more(wanted.size - i) + gap else 0f
            val free = (if (line == 0) end else room) - left - rest
            // on the other lines only a tag wider than a whole line can be too wide here
            if (free < minOf(w, least)) return out
            val width = if (w <= free) w else cut(i, free)
            out += Place(line, left, width)
            left += width + gap
        }
        return out
    }

    /**
     * Left edges of the columns for facts that need [widths]: all side by side if they fit into [room] with [gap] between them. The spare
     * room is shared out between them, up to [most] from one to the next. Otherwise two columns of the same width, or one if
     * the widest fact does not fit into half of the room either.
     */
    fun columns(widths: List<Float>, gap: Float, most: Float, room: Float): List<Float> {
        if (widths.size < 2) return widths.map { 0f }
        val space = (room - widths.sum()) / (widths.size - 1)
        if (space >= gap) {
            var left = 0f
            return widths.map { w -> left.also { left += w + minOf(space, most) } }
        }
        val half = (room - gap) / 2
        return if (widths.max() <= half) listOf(0f, half + gap) else listOf(0f)
    }
}
