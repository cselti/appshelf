package io.github.xtratter.appshelf

import android.app.AlertDialog

/**
 * An opened list brings its notes, ratings, favourites, links and tags. That is how they get to a new phone. But the list of another phone may be
 * opened only to look at it, and then this phone's own ones must not change without a question.
 */
internal object TakeOver {
    /** Is a list from the [device] one of another phone than [me]? Both as [Apps.device] writes them; Android may have been updated since. A CSV does not say it. */
    fun ofOther(device: String, me: String): Boolean = phone(device).let { it.isNotEmpty() && it != phone(me) }

    private fun phone(device: String) = device.substringBeforeLast(" · Android").trim()

    /** Has the phone anything of its own? If not, it is a new one, and there is nothing to ask about. */
    fun hasOwn(links: Map<String, LinkEntry>, reviews: ReviewBook, tags: TagBook): Boolean = links.values.any { it.links.isNotEmpty() } ||
        reviews.only(reviews.pkgs) != ReviewBook() || tags.apps.values.any { it.tags.isNotEmpty() }

    /** The apps about which this phone would say something else after taking over what the list [s] has, and not only with another date. */
    fun affected(s: Snapshot, links: Map<String, LinkEntry>, reviews: ReviewBook, tags: TagBook): Set<String> {
        val all = Reviews.merge(reviews, s.reviews)
        val newLinks = Entry.merge(links, s.links); val newTags = Entry.merge(tags.apps, s.tags)
        fun names(e: TagEntry?) = e?.tags.orEmpty().mapTo(HashSet()) { Tags.key(it) }
        return (s.links.keys + s.reviews.pkgs + s.tags.keys).filterTo(LinkedHashSet()) { pkg ->
            newLinks[pkg]?.links.orEmpty() != links[pkg]?.links.orEmpty() || names(newTags[pkg]) != names(tags.apps[pkg]) ||
                all.note(pkg) != reviews.note(pkg) || all.rate(pkg) != reviews.rate(pkg) || all.favorite(pkg) != reviews.favorite(pkg)
        }
    }
}

/** Call [open] with whether to take over what the list [s] says about its apps; ask first if it is from another phone and would change something here. */
internal fun MainActivity.askTakeOver(s: Snapshot, open: (Boolean) -> Unit) {
    val links = LinkStore.mine(this); val reviews = ReviewStore.book(this); val tags = TagStore.book(this)
    if (!TakeOver.ofOther(s.device, Apps.device(this)) || !TakeOver.hasOwn(links, reviews, tags)) return open(true)
    val n = TakeOver.affected(s, links, reviews, tags).size
    if (n == 0) return open(true)
    AlertDialog.Builder(this).setTitle(getString(R.string.to_title, s.device.substringBeforeLast(" · Android")))
        .setMessage(resources.getQuantityString(R.plurals.to_text, n, n) + "\n\n" + getString(R.string.to_text2))
        .setPositiveButton(R.string.to_take) { _, _ -> open(true) }
        .setNeutralButton(R.string.to_look) { _, _ -> open(false) }
        .setNegativeButton(R.string.cancel, null)
        .show().also { Ui.glassDialog(it) }
}
