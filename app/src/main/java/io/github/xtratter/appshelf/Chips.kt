package io.github.xtratter.appshelf

import io.github.xtratter.uikit.Expressive
import io.github.xtratter.uikit.Haptics
import io.github.xtratter.uikit.Help
import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView

/** A round spot of [color], [size] dp across: sources and tags are told apart by it. */
internal fun dot(ctx: Context, color: Int, size: Float = 8f) = GradientDrawable().apply {
    shape = GradientDrawable.OVAL
    setColor(color)
    Ui.dp(ctx, size).toInt().let { setSize(it, it) }
}

/** Text on a selected chip, which has the accent colour: the background of the theme, light in the light one and dark in the others. */
private val onSelected get() = Ui.base

/** Add a filter chip to the row [box]; [help] is what a long press explains, 0 — it does something else. */
internal fun MainActivity.addChip(box: LinearLayout, label: String, sel: Boolean, icon: Drawable?, help: Int, onClick: () -> Unit): TextView {
    val a = this
    val chip = TextView(a).apply {
        text = label
        if (help != 0) Help.attach(this, label.substringBefore(" · "), getString(help))
        textSize = 13.5f
        typeface = Ui.medium
        gravity = Gravity.CENTER
        setPadding(dp(if (icon != null) 12f else 16f), 0, dp(16f), 0)
        if (Ui.EXPRESSIVE) {
            // the same rounded rectangle in every state, only the colours change; not Ui.pill for the selected one: it is black in AMOLED
            setTextColor(if (sel) onSelected else Ui.TEXT)
            val shape = if (sel) Expressive.pill(a, Ui.primary, 12f) else Ui.pill(a, Ui.surfaceContainer, Ui.ink(0x26), 12f)
            // wrapped, because Expressive.morph would turn a bare shape into a capsule after a press
            background = InsetDrawable(shape, 0)
            // some dots have a colour close to the accent, or the same
            if (sel) (icon as? GradientDrawable)?.setStroke(dp(1.5f), onSelected)
        } else {
            setTextColor(if (sel) Ui.ON_ACCENT else Ui.TEXT)
            background = if (sel) Ui.pill(a, Ui.primary) else Ui.pill(a, Ui.card, Ui.ink(0x33))
        }
        isSelected = sel   // for TalkBack
        foreground = Ui.ripple(a, if (Ui.EXPRESSIVE) 12f else 100f)
        if (icon != null) {
            if (icon.bounds.isEmpty) icon.setBounds(0, 0, icon.intrinsicWidth, icon.intrinsicHeight)
            setCompoundDrawablesRelative(icon, null, null, null)
            compoundDrawablePadding = dp(8f)
        }
        setOnClickListener { onClick() }
        Haptics.onClick(this, Haptics.Kind.TICK)
    }
    box.addView(chip, LinearLayout.LayoutParams(-2, dp(if (Ui.EXPRESSIVE) 40f else 36f)).apply { rightMargin = dp(8f) })
    return chip
}

/** What [a] has for the [order] of its list: a date or the size; for the order by name the install date, or when it was uninstalled. Empty — not known. */
internal fun MainActivity.orderText(a: AppInfo, order: AppOrder): String = when (order) {
    AppOrder.NAME -> orderText(a, if (a.uninstalled > 0) AppOrder.UNINSTALLED else AppOrder.INSTALLED)
    AppOrder.INSTALLED -> dateText(a.firstInstall)
    AppOrder.UPDATED -> dateText(a.lastUpdate)
    AppOrder.SIZE -> Ui.apkSize(this, a)
    // a date that was only noticed must not look exact
    AppOrder.UNINSTALLED -> dateText(a.uninstalled).let { if (a.noticed) getString(R.string.gn_by, it) else it }
}

/** What a detailed row of [a] shows more: the version and what its list, in the model [m], has values for, where to download the app, and whether there is a copy of it. */
internal fun MainActivity.details(a: AppInfo, m: ListModel): Details {
    val links = LinkStore.forApp(this, a.pkg).map { it.first }
    return Details(listOf(Fact(null, Updates.brief(a.versionName))) + (m.orders - AppOrder.NAME).map {
        if (it == AppOrder.UNINSTALLED) Fact(it, orderText(a, it), if (a.archived) R.string.d_archived else R.string.d_uninstalled) else Fact(it, orderText(a, it))
    },
        links.firstOrNull()?.let { LinkStore.name(this, it) + " · " + Links.short(it.url) }.orEmpty(), links.size - 1, backupFor(a.pkg) != null)
}

private fun MainActivity.chipIcon(image: Int, color: Int) = getDrawable(image)!!.mutate().apply { setTint(color); setBounds(0, 0, dp(16f), dp(16f)) }

/** The list that the filters are for: the apps of the phone or of an opened list, or the uninstalled ones. */
internal val MainActivity.listed get() = if (onlyGone) goneModel else model

/**
 * The first chip: how the list is sorted. It is not a filter, so it never looks selected and «All» does not reset it. Also there if
 * the list can only be sorted by name (an opened file without dates): it may still be reversed.
 */
private fun MainActivity.renderOrder() {
    val m = listed
    val chip = addChip(chipsBox, getString(m.order.chip), false, chipIcon(if (m.reversed) R.drawable.ic_sort_reversed else R.drawable.ic_sort, Ui.TEXT2), 0) { pickOrder() }
    Help.attach(chip, R.string.so_title, R.string.h_sort)
    chip.contentDescription = getString(R.string.so_title) + ": " + getString(if (m.reversed) m.order.reversed else m.order.title)
}

/** The window «Sort by»: a tap on an order sorts the list and closes it. The switch below reverses the order at once and leaves it open. */
private fun MainActivity.pickOrder() {
    // of the list that is there now: another one may come while the window is open, and it can have more orders than there are buttons
    val m = listed
    val orders = m.orders
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20f), dp(6f), dp(20f), 0) }
    val group = RadioGroup(this)
    box.addView(group)
    val dialog = AlertDialog.Builder(this).setTitle(R.string.so_title).setView(ScrollView(this).apply { addView(box) })
        .setNegativeButton(R.string.close, null).create()
    for (o in orders) group.addView(RadioButton(this).apply {
        id = View.generateViewId()
        textSize = 16f; setTextColor(Ui.TEXT); buttonTintList = ColorStateList.valueOf(Ui.primary)
        minHeight = dp(48f)
        setPadding(dp(6f), 0, 0, 0)
        isChecked = o == m.order
        setOnClickListener {
            // an opened list may be by name only because it has no values for the chosen order: that choice stays for the own list
            if (o != m.order) { if (m === goneModel) prefs.goneOrder = o else prefs.appOrder = o; render() }
            dialog.dismiss()
        }
    }, LinearLayout.LayoutParams(-1, -2))
    // the orders say what they do now: «Largest APK» or «Smallest APK»
    fun name() = orders.forEachIndexed { i, o -> (group.getChildAt(i) as RadioButton).setText(if (m.reversed) o.reversed else o.title) }
    name()
    val kit = DialogKit(this)
    box.addView(kit.divider())
    box.addView(kit.switch(R.string.so_reverse, m.reversed) { on ->
        if (m === goneModel) prefs.goneOrderReversed = on else prefs.appOrderReversed = on
        render(); name()
    }.apply { setPadding(dp(6f), 0, 0, 0) }, LinearLayout.LayoutParams(-1, -2))
    dialog.show()
    Ui.glassDialog(dialog)
}

/**
 * The order of the list and all rows of filters for [apps]: the sources with «All», «Left out», «Uninstalled», «Updates» and «APK without a link»,
 * the tags, and favourites with notes and ratings. With «Uninstalled» they are for the [gone] apps; «All» always counts the installed ones. A filter that no
 * app of this phone has is taken off, because without its chip nobody could do that. With «Uninstalled» it stays, with its chip: it was chosen for the
 * other list and is still on there. Those that only make sense for installed apps are hidden then and wait for them.
 */
internal fun MainActivity.renderChips(apps: List<AppInfo>, gone: List<AppInfo>, memo: RenderMemo) {
    chipsBox.removeAllViews()
    // the last one is installed again or forgotten: without its chip the filter could not be taken off. No apps: still loading
    if (gone.isEmpty() && apps.isNotEmpty()) onlyGone = false
    val shown = if (onlyGone) gone else apps
    val own = restore == null && !onlyGone
    renderTags(tagsRow, shown)
    renderReviews(reviewsRow, shown)
    if (apps.isEmpty()) return
    renderOrder()
    val found = shown.groupingBy { it.source }.eachCount()
    filter?.let { if (it !in found && !onlyGone) filter = null }
    val counts = (found + listOfNotNull(filter?.takeIf { it !in found }?.let { it to 0 })).entries.sortedByDescending { it.value }
    // the last such app is put back: without its chip the filter could not be taken off
    val out = if (own) prefs.excluded.let { excl -> apps.count { it.pkg in excl } } else 0
    if (out == 0 && !onlyGone) onlyLeftOut = false
    fun chip(label: String, sel: Boolean, dot: Int?, help: Int, onClick: () -> Unit) = addChip(chipsBox, label, sel, dot?.let { dot(this, it) }, help, onClick)
    chip(getString(R.string.all) + " · " + apps.size, !filtered, null, R.string.h_chip_all) {
        clearFilters(); render()
    }
    if (out > 0) chip(getString(R.string.out_chip) + " · " + out, onlyLeftOut, null, 0) {
        onlyLeftOut = !onlyLeftOut; render()
    }.setOnLongClickListener { SaveChoice.pickLeftOut(this); true }
    if (gone.isNotEmpty()) chip(getString(R.string.hi_removed) + " · " + gone.size, onlyGone, null, R.string.h_chip_gone) {
        onlyGone = !onlyGone; render()
    }
    // updates from GitHub come before the sources, if there are any
    val upd = if (own) apps.count { memo.update(it) != null } else 0
    if (own && (upd > 0 || onlyUpdates)) chip(getString(R.string.upd_chip) + " · " + upd, onlyUpdates, Ui.primary, R.string.h_chip_updates) {
        onlyUpdates = !onlyUpdates; render()
    }
    for ((src, count) in counts) {
        chip(getString(src.title) + " · " + count, filter == src, src.color, R.string.h_chip) {
            filter = if (filter == src) null else src; render()
        }
    }
    // apps from APK files, for which it is not known where to get them later
    val without = if (own) apps.count { memo.needsLink(it) } else 0
    if (own && (without > 0 || noLink)) chip(getString(R.string.no_link_chip) + " · " + without, noLink, null, R.string.h_chip_no_link) {
        noLink = !noLink; render()
    }
}

/** How many of [apps] have each tag; tags without apps are not in the map. */
internal fun MainActivity.tagCounts(apps: List<AppInfo>): Map<Tag, Int> {
    val book = TagStore.book(this)
    return apps.flatMap { book.of(it.pkg) }.groupingBy { it }.eachCount()
}

/**
 * The row of tags under the source chips: a tap adds the tag to the filter or takes it out, a long press opens its menu.
 * After them, a chip for the apps without tags. Hidden while there are no tags. For an opened list and the uninstalled apps it has only the tags of these apps, and those that are on as a filter.
 */
internal fun MainActivity.renderTags(row: HorizontalScrollView, apps: List<AppInfo>) {
    val box = row.getChildAt(0) as LinearLayout
    box.removeAllViews()
    if (apps.isEmpty()) { row.visibility = View.GONE; return }   // still loading: the filter stays as it was
    if (TagStore.tellDamaged(this)) TagDialogs.damaged(this)
    val counts = tagCounts(apps)
    val own = restore == null && !onlyGone
    val all = TagStore.book(this).tags
    val tags = all.filter { own || it in counts || onlyGone && tagFilter.any { f -> Tags.same(it.name, f) } }
    tagFilter = tagFilter.filterTo(LinkedHashSet()) { f -> tags.any { Tags.same(it.name, f) } }
    // the last such app has got a tag, or there are no tags any more: without the chip the filter could not be taken off
    val without = if (tags.isEmpty()) 0 else TagStore.book(this).let { b -> apps.count { b.of(it.pkg).isEmpty() } }
    if (without == 0 && !(onlyGone && all.isNotEmpty())) untagged = false
    row.visibility = if (tags.isEmpty() && !untagged) View.GONE else View.VISIBLE
    if (tags.isEmpty() && !untagged) return
    for (t in tags) {
        val sel = tagFilter.any { Tags.same(it, t.name) }
        addChip(box, t.name + " · " + (counts[t] ?: 0), sel, dot(this, t.color), R.string.h_tags) {
            tagFilter = if (sel) Tags.replaced(tagFilter, t.name, null) else tagFilter + t.name
            render()
        }.setOnLongClickListener { TagDialogs.menu(this, t.name); true }
    }
    if (without > 0 || untagged) addChip(box, getString(R.string.tg_without) + " · " + without, untagged, null, R.string.h_chip_untagged) {
        untagged = !untagged; render()
    }
    if (own) addChip(box, getString(R.string.tg_add), false, null, R.string.h_tags) { TagDialogs.edit(this, null) }
}

/**
 * The row under the tags: favourites, apps with a note, and the ratings that [apps] have, the best first. Several ratings add up, the
 * other filters narrow the list. Hidden if there is nothing of this.
 */
private fun MainActivity.renderReviews(row: HorizontalScrollView, apps: List<AppInfo>) {
    val box = row.getChildAt(0) as LinearLayout
    box.removeAllViews()
    if (apps.isEmpty()) { row.visibility = View.GONE; return }   // still loading: the filter stays as it was
    val book = ReviewStore.book(this)
    val noted = apps.count { book.note(it.pkg).isNotEmpty() }
    val counts = apps.groupingBy { book.rate(it.pkg) }.eachCount().filterKeys { it > 0 }
    val loved = apps.count { book.favorite(it.pkg) }
    // the last such app is gone: without its chip the filter could not be taken off
    if (!onlyGone) {
        if (loved == 0) onlyFavorites = false
        if (noted == 0) onlyNotes = false
        rateFilter = rateFilter intersect counts.keys
    }
    val rates = counts.keys + rateFilter
    row.visibility = if (loved == 0 && noted == 0 && rates.isEmpty() && !onlyFavorites && !onlyNotes) View.GONE else View.VISIBLE
    fun icon(image: Int, sel: Boolean, color: Int) = chipIcon(image, if (sel) onSelected else color)
    if (loved > 0 || onlyFavorites) addChip(box, getString(R.string.fv_chip) + " · " + loved, onlyFavorites, icon(R.drawable.ic_heart, onlyFavorites, Heart.color),
        R.string.h_chip_favorite) { onlyFavorites = !onlyFavorites; render() }
    if (noted > 0 || onlyNotes) addChip(box, getString(R.string.note_section) + " · " + noted, onlyNotes, icon(R.drawable.ic_note, onlyNotes, Ui.TEXT2),
        R.string.h_chip_note) { onlyNotes = !onlyNotes; render() }
    for (rate in rates.sortedDescending()) {
        val sel = rate in rateFilter
        addChip(box, Stars.short(rate) + " · " + (counts[rate] ?: 0), sel, null, R.string.h_chip_rate) {
            rateFilter = if (sel) rateFilter - rate else rateFilter + rate
            render()
        }.apply {
            val star = text.indexOf(Stars.short(rate))
            if (!sel) text = SpannableString(text).apply { setSpan(ForegroundColorSpan(Stars.gold), star, star + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
            // TalkBack reads this instead of the star
            contentDescription = getString(R.string.rt_n, rate, Reviews.MAX_RATE) + " · " + (counts[rate] ?: 0)
        }
    }
}
