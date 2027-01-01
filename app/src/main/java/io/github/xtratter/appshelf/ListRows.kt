package io.github.xtratter.appshelf

// What the app list shows: the same filters, search and rows for the apps of the phone or of an opened list, and for the uninstalled ones.

/** Those of [apps], a list of the model [m], that the filters and the search let through. During a search the filters are hidden, so it looks among all. */
internal fun MainActivity.found(apps: List<AppInfo>, m: ListModel, memo: RenderMemo): List<AppInfo> {
    val tags = TagStore.book(this)
    val reviews = ReviewStore.book(this)
    val restoring = restore != null
    val own = !restoring && !onlyGone   // what these filters are about are apps that are installed
    var shown = apps
    if (!searching) {
        filter?.let { f -> shown = shown.filter { it.source == f } }
        shown = shown.filter { tags.matches(it.pkg, tagFilter, untagged) && reviews.matches(it.pkg, rateFilter, onlyNotes, onlyFavorites) }
        if (own && onlyLeftOut) prefs.excluded.let { excl -> shown = shown.filter { it.pkg in excl } }
        if (own && noLink) shown = shown.filter { memo.needsLink(it) }
        if (own && onlyUpdates) shown = shown.filter { memo.update(it) != null }
        if (restoring && missingOnly) shown = shown.filter { it.pkg !in installedPkgs }
    }
    if (query.isEmpty()) return shown
    val q = query.lowercase()
    // by name, package and the user's notes
    return shown.filter { m.matches(it, q) { reviews.note(it.pkg) } }
}

/** The rows for [apps], a list of the model [m], with its [headings] between them. */
internal fun MainActivity.rows(apps: List<AppInfo>, m: ListModel, memo: RenderMemo, headings: Boolean = true): List<Any> {
    val items = ArrayList<Any>()
    val tags = TagStore.book(this)
    val reviews = ReviewStore.book(this)
    val restoring = restore != null
    val excl = prefs.excluded
    val style = prefs.rowStyle
    val above = if (headings) AppSort.headings(apps, m.order, getString(R.string.so_unknown)) else emptyList()
    for ((n, a) in apps.withIndex()) {
        above.getOrNull(n)?.let { items += it }
        val gone = a.uninstalled > 0
        val own = !restoring && !gone   // on this phone, in its own list
        val missing = restoring && a.pkg !in installedPkgs
        items += Row(a, sourceText(a), if (style == RowStyle.DETAILED) "" else orderText(a, m.order), if (own) null else !missing && !gone,
            excluded = own && a.pkg in excl, selected = a.pkg in selected,
            update = if (own) memo.update(a)?.let { Updates.numbers(it.tag).joinToString(".").ifEmpty { it.tag } } else null,
            link = if (missing) LinkStore.forApp(this, a.pkg).firstOrNull()?.let { getString(Links.kind(it.first.url).title) }
                ?: backupToRestore(a)?.let { getString(R.string.bk_row) } else null,
            note = reviews.note(a.pkg), tags = tags.of(a.pkg), rate = reviews.rate(a.pkg), favorite = reviews.favorite(a.pkg),
            size = if (style == RowStyle.NORMAL && m.order != AppOrder.SIZE) Ui.apkSize(this, a) else "", order = m.order, style = style) { details(a, m) }
    }
    return items
}
