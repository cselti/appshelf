package io.github.xtratter.appshelf

/**
 * What kind of app it is, for suggesting tags. The list is our own: whatever knows categories of apps is mapped to it, and
 * now that is only Android itself. The [id] is what files store, so it never changes; the names on the screen are strings.
 * No Android dependencies, covered by unit tests.
 */
enum class Category(val id: String) {
    GAMES("games"), MUSIC("music"), VIDEO("video"), PHOTOS("photos"), SOCIAL("social"), NEWS("news"), MAPS("maps"),
    PRODUCTIVITY("productivity"), ACCESSIBILITY("accessibility");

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
