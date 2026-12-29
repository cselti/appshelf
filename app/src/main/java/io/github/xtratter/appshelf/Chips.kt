package io.github.xtratter.appshelf

import io.github.xtratter.uikit.Expressive
import io.github.xtratter.uikit.Haptics
import io.github.xtratter.uikit.Help
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/** A round spot of [color], [size] dp across: sources and tags are told apart by it. */
internal fun dot(ctx: Context, color: Int, size: Float = 8f) = GradientDrawable().apply {
    shape = GradientDrawable.OVAL
    setColor(color)
    Ui.dp(ctx, size).toInt().let { setSize(it, it) }
}

/** Add a filter chip to the row [box]; [help] is what a long press explains. */
internal fun MainActivity.addChip(box: LinearLayout, label: String, sel: Boolean, dot: Int?, help: Int, onClick: () -> Unit): TextView {
    val a = this
    val chip = TextView(a).apply {
        text = label
        Help.attach(this, label.substringBefore(" · "), getString(help))
        textSize = 13.5f
        typeface = Ui.medium
        gravity = Gravity.CENTER
        setPadding(dp(if (dot != null) 12f else 16f), 0, dp(16f), 0)
        if (Ui.EXPRESSIVE) {
            // selected: a capsule in the secondary tone with a check mark; the others are rounded rectangles
            if (sel) text = "✓  $label"
            setTextColor(if (sel) Ui.onSecondaryContainer else Ui.TEXT)
            background = if (sel) Expressive.pill(a, Ui.secondaryContainer, 100f)
            else Ui.pill(a, Ui.surfaceContainer, Ui.ink(0x26), 12f)
        } else {
            setTextColor(if (sel) Ui.ON_ACCENT else Ui.TEXT)
            background = if (sel) Ui.pill(a, Ui.primary) else Ui.pill(a, Ui.card, Ui.ink(0x33))
        }
        foreground = Ui.ripple(a, 100f)
        if (dot != null) {
            setCompoundDrawablesRelativeWithIntrinsicBounds(dot(a, dot), null, null, null)
            compoundDrawablePadding = dp(8f)
        }
        setOnClickListener { onClick() }
        Haptics.onClick(this, Haptics.Kind.TICK)
    }
    box.addView(chip, LinearLayout.LayoutParams(-2, dp(if (Ui.EXPRESSIVE) 40f else 36f)).apply { rightMargin = dp(8f) })
    return chip
}

/** Both rows of filters for [apps]: the sources with «All», «Updates» and «APK without a link», and the tags. */
internal fun MainActivity.renderChips(apps: List<AppInfo>, memo: RenderMemo) {
    chipsBox.removeAllViews()
    renderTags(tagsRow, apps)
    if (apps.isEmpty()) return
    val counts = apps.groupingBy { it.source }.eachCount().entries.sortedByDescending { it.value }
    if (filter != null && counts.none { it.key == filter }) filter = null
    fun chip(label: String, sel: Boolean, dot: Int?, help: Int, onClick: () -> Unit) = addChip(chipsBox, label, sel, dot, help, onClick)
    chip(getString(R.string.all) + " · " + apps.size, filter == null && tagFilter.isEmpty() && !noLink && !onlyUpdates, null, R.string.h_chip_all) {
        clearFilters(); render()
    }
    // updates from GitHub come first, if there are any
    val upd = if (restore == null) apps.count { memo.update(it) != null } else 0
    if (upd > 0 || onlyUpdates) chip(getString(R.string.upd_chip) + " · " + upd, onlyUpdates, Ui.primary, R.string.h_chip_updates) {
        onlyUpdates = !onlyUpdates; render()
    }
    for ((src, count) in counts) {
        chip(getString(src.title) + " · " + count, filter == src, src.color, R.string.h_chip) {
            filter = if (filter == src) null else src; render()
        }
    }
    // apps from APK files, for which it is not known where to get them later
    val without = if (restore == null) apps.count { memo.needsLink(it) } else 0
    if (without > 0 || noLink) chip(getString(R.string.no_link_chip) + " · " + without, noLink, null, R.string.h_chip_no_link) {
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
 * Hidden while there are no tags. For an opened list it has only the tags of its apps.
 */
internal fun MainActivity.renderTags(row: HorizontalScrollView, apps: List<AppInfo>) {
    val box = row.getChildAt(0) as LinearLayout
    box.removeAllViews()
    if (apps.isEmpty()) { row.visibility = View.GONE; return }   // still loading: the filter stays as it was
    if (TagStore.tellDamaged(this)) TagDialogs.damaged(this)
    val counts = tagCounts(apps)
    val tags = TagStore.book(this).tags.filter { restore == null || it in counts }
    tagFilter = tagFilter.filterTo(LinkedHashSet()) { f -> tags.any { Tags.same(it.name, f) } }
    row.visibility = if (tags.isEmpty()) View.GONE else View.VISIBLE
    if (tags.isEmpty()) return
    for (t in tags) {
        val sel = tagFilter.any { Tags.same(it, t.name) }
        addChip(box, t.name + " · " + (counts[t] ?: 0), sel, t.color, R.string.h_tags) {
            tagFilter = if (sel) Tags.replaced(tagFilter, t.name, null) else tagFilter + t.name
            render()
        }.setOnLongClickListener { TagDialogs.menu(this, t.name); true }
    }
    if (restore == null) addChip(box, getString(R.string.tg_add), false, null, R.string.h_tags) { TagDialogs.edit(this, null) }
}
