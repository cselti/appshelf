package io.github.xtratter.appshelf

/**
 * The table of the categories of the apps that F-Droid knows (data/categories.txt in the repository, made by
 * tools/fdroid_categories.py): which of our categories each app is. Lines with # are notes, one of them has the day of the
 * index; [id] starts the apps of a category, one package in a line. No Android dependencies, covered by unit tests.
 */
object FdroidTable {
    private const val MARK = "# AppShelf-categories"
    private const val DAY = "# index:"

    /** Is this text such a table at all? Not, for example, a page that a server sends instead of a missing file. */
    fun valid(text: String): Boolean = text.startsWith(MARK)

    /** The day of the index of F-Droid the table was made from, as «2026-12-28»; empty — the table does not say. */
    fun day(text: String): String =
        text.lineSequence().takeWhile { it.startsWith("#") }.firstOrNull { it.startsWith(DAY) }?.removePrefix(DAY)?.trim().orEmpty()

    /**
     * The category of every app in the table. A section with an id that this version does not know is left out: a later
     * table may have more categories. Of an app that is there twice, the first place counts.
     */
    fun parse(text: String): Map<String, Category> {
        require(valid(text)) { "not a table of categories" }
        val out = HashMap<String, Category>()
        var category: Category? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line.isEmpty() || line.startsWith("#") -> {}
                line.startsWith("[") -> category = Category.byId(line.removePrefix("[").removeSuffix("]"))
                else -> category?.let { out.putIfAbsent(line, it) }
            }
        }
        return out
    }
}
