package io.github.xtratter.appshelf

/** What «Forget» takes away with an uninstalled app, each choice also what the ones before it do. The names are stored in the settings, so they never change. */
enum class ForgetScope {
    /** Nothing is deleted: the app is only not in the list of uninstalled apps any more. */
    LIST,
    /** Its entries in the history. */
    HISTORY,
    /** What the user has added to it: the note, tags, rating, mark of a favourite and links. */
    ALL,
}

/**
 * Something that AppShelf has about an app and [scope] is the first choice to delete. What is [shared] is in links.json on the WebDAV
 * server and in a shared backup folder: deleted here, it also disappears on the other phones that share it.
 */
enum class Kept(val scope: ForgetScope, val shared: Boolean = false) {
    ENTRIES(ForgetScope.HISTORY),
    NOTES(ForgetScope.ALL, true),
    TAGS(ForgetScope.ALL),
    RATES(ForgetScope.ALL, true),
    FAVORITES(ForgetScope.ALL, true),
    LINKS(ForgetScope.ALL, true),
}

/** Forgetting uninstalled apps: what would be lost. No Android dependencies, covered by unit tests; [HistoryStore] keeps which apps are forgotten. */
object Forget {
    /** How much of each kind is deleted with the apps [pkgs]; what they do not have is left out. [entries] are the numbers of entries in the history. */
    fun lost(pkgs: Collection<String>, scope: ForgetScope, entries: Map<String, Int>, tags: TagBook, reviews: ReviewBook, links: Map<String, LinkEntry>): Map<Kept, Int> =
        Kept.entries.filter { it.scope <= scope }.associateWith { kind ->
            pkgs.sumOf { pkg ->
                when (kind) {
                    Kept.ENTRIES -> entries[pkg] ?: 0
                    Kept.NOTES -> if (reviews.note(pkg).isEmpty()) 0 else 1
                    Kept.TAGS -> tags.of(pkg).size
                    Kept.RATES -> if (reviews.rate(pkg) == 0) 0 else 1
                    Kept.FAVORITES -> if (reviews.favorite(pkg)) 1 else 0
                    Kept.LINKS -> links[pkg]?.links.orEmpty().size
                }
            }
        }.filterValues { it > 0 }
}
