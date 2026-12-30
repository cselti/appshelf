package io.github.xtratter.appshelf

import kotlin.random.Random

/**
 * What kind of app it is, for suggesting tags. The list is our own: whatever knows categories of apps is mapped to it:
 * Android itself ([of]), Google Play ([PlayCategory]), the link catalog and the table of F-Droid ([FdroidTable]). The [id] is what files store, so it never changes; the names on
 * the screen are strings. New values go to the end. No Android dependencies, covered by unit tests.
 */
enum class Category(val id: String) {
    GAMES("games"), MUSIC("music"), VIDEO("video"), PHOTOS("photos"), SOCIAL("social"), NEWS("news"), MAPS("maps"),
    PRODUCTIVITY("productivity"), ACCESSIBILITY("accessibility"),
    // these Android does not have
    TOOLS("tools"), FINANCE("finance"), SHOPPING("shopping"), HEALTH("health"), EDUCATION("education"), BOOKS("books"),
    TRAVEL("travel"), FOOD("food"), WEATHER("weather"), SPORTS("sports"), LIFESTYLE("lifestyle"), DESIGN("design"),
    VEHICLES("vehicles"), PERSONALIZATION("personalization"),
    // these come only from the table of F-Droid
    SECURITY("security"), DEVELOPMENT("development"), INTERNET("internet"), MEDIA("media");

    companion object {
        /** In the order of the numbers of ApplicationInfo.category: CATEGORY_GAME is 0, CATEGORY_ACCESSIBILITY is 8. */
        private val ANDROID = listOf(GAMES, MUSIC, VIDEO, PHOTOS, SOCIAL, NEWS, MAPS, PRODUCTIVITY, ACCESSIBILITY)

        /** The category with this [id]; null if there is none, also for an id that only a later version knows. */
        fun byId(id: String): Category? = entries.firstOrNull { it.id == id }

        /**
         * What Android says about an app: [android] is ApplicationInfo.category, which is -1 if neither the developer nor
         * the store that installed the app has set it. [game] is the older mark of a game, used only without a category.
         */
        fun of(android: Int, game: Boolean): Category? = ANDROID.getOrNull(android) ?: if (game) GAMES else null
    }
}

/**
 * Apps of one [category] and the [tag] suggested for them. If [new], the tag is not there yet and would be created with
 * this name and colour. Nothing is changed before [Suggest.apply].
 */
data class Suggestion(val category: Category, val tag: Tag, val new: Boolean, val apps: List<AppInfo>)

/**
 * Suggesting tags from the categories of apps. Functions that change a [TagBook] return a new one. No Android
 * dependencies, covered by unit tests.
 */
object Suggest {
    /** What kind an app is when several [sources] may know it: the first one that does decides. */
    fun first(vararg sources: (AppInfo) -> Category?): (AppInfo) -> Category? = { app -> sources.firstNotNullOfOrNull { it(app) } }

    /**
     * The tag for apps of the [category]: the one that has the category stored (the user may have renamed it), otherwise
     * the one with the [name] of the category in the language of the phone; null — there is none yet.
     */
    fun target(book: TagBook, category: Category, name: String): Tag? = book.forCategory(category) ?: book.find(Tags.clean(name))

    private fun suggestion(book: TagBook, category: Category, names: Map<Category, String>, apps: List<AppInfo>, used: MutableList<Int>,
                           random: Random): Suggestion? {
        val name = Tags.clean(names[category].orEmpty())
        if (name.isEmpty()) return null
        val old = target(book, category, name)
        val tag = old ?: Tag(name, Tags.freshColor(used, random), category).also { used += it.color }
        return Suggestion(category, tag, old == null, apps)
    }

    /**
     * What to suggest for the [apps]: only for those without tags, so that the user's own order stays. [names] are the
     * names of the categories for new tags, [categoryOf] says what kind an app is. In the order of the list of tags;
     * each new tag has a colour of its own.
     */
    fun of(book: TagBook, apps: List<AppInfo>, names: Map<Category, String>, categoryOf: (AppInfo) -> Category? = { it.category },
           random: Random = Random.Default): List<Suggestion> {
        val groups = apps.filter { book.of(it.pkg).isEmpty() }.groupBy(categoryOf)
        val used = book.tags.mapTo(ArrayList()) { it.color }
        val found = Category.entries.mapNotNull { c -> groups[c]?.let { suggestion(book, c, names, it, used, random) } }
        val order = Tags.sorted(found.map { it.tag }.distinct())
        return found.sortedBy { order.indexOf(it.tag) }
    }

    /** The suggestion for one [app], also if it has tags already; null — nothing is known about its kind. */
    fun forApp(book: TagBook, app: AppInfo, names: Map<Category, String>, categoryOf: (AppInfo) -> Category? = { it.category },
               random: Random = Random.Default): Suggestion? =
        categoryOf(app)?.let { suggestion(book, it, names, listOf(app), book.tags.mapTo(ArrayList()) { t -> t.color }, random) }

    /**
     * Do what the user has confirmed: create the tags that are missing and put the tags on the apps of the [chosen]
     * suggestions. A tag that is used by its name becomes the one for the category, unless it belongs to another one. A
     * suggestion without apps changes nothing.
     * With [untagged], the tags are for many apps at once: an app that has got a tag since the suggestion was made is left
     * alone, and the tags are undated ([Tags.guess]), so that a tag the user has given an app by hand wins, also when it
     * comes later from another phone. Without it, the user has ticked the tag for these apps, and [now] is the date.
     */
    fun apply(b: TagBook, chosen: List<Suggestion>, now: Long, untagged: Boolean = true, random: Random = Random.Default): TagBook {
        var book = b
        for (s in chosen) {
            val pkgs = s.apps.map { it.pkg }.filter { !untagged || b.of(it).isEmpty() }
            if (pkgs.isEmpty()) continue
            val name = Tags.clean(s.tag.name)
            var tag = target(book, s.category, name)
            if (tag == null) {
                // the colour that the user has seen, unless another tag has taken it since
                val colors = book.tags.map { it.color }
                book = Tags.put(book, null, name, if (s.tag.color in colors) Tags.freshColor(colors, random) else s.tag.color, now)
                tag = book.find(name) ?: continue
            }
            if (tag.category == null) book = Tags.own(book, tag.name, s.category)
            book = if (untagged) Tags.guess(book, pkgs, tag.name) else Tags.change(book, pkgs, setOf(tag.name), emptySet(), now)
        }
        return book
    }
}
