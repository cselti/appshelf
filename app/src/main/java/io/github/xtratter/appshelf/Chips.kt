package io.github.xtratter.appshelf

import io.github.xtratter.uikit.Expressive
import io.github.xtratter.uikit.Haptics
import io.github.xtratter.uikit.Help
import android.content.Context
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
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
internal fun MainActivity.addChip(box: LinearLayout, label: String, sel: Boolean, icon: Drawable?, help: Int, onClick: () -> Unit): TextView {
    val a = this
    val chip = TextView(a).apply {
        text = label
        Help.attach(this, label.substringBefore(" · "), getString(help))
        textSize = 13.5f
        typeface = Ui.medium
        gravity = Gravity.CENTER
        setPadding(dp(if (icon != null) 12f else 16f), 0, dp(16f), 0)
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

/** All rows of filters for [apps]: the sources with «All», «Updates» and «APK without a link», the tags, and notes with ratings. */
internal fun MainActivity.renderChips(apps: List<AppInfo>, memo: RenderMemo) {
    chipsBox.removeAllViews()
    renderTags(tagsRow, apps)
    renderReviews(reviewsRow, apps)
    if (apps.isEmpty()) return
    val counts = apps.groupingBy { it.source }.eachCount().entries.sortedByDescending { it.value }
    if (filter != null && counts.none { it.key == filter }) filter = null
    fun chip(label: String, sel: Boolean, dot: Int?, help: Int, onClick: () -> Unit) = addChip(chipsBox, label, sel, dot?.let { dot(this, it) }, help, onClick)
    chip(getString(R.string.all) + " · " + apps.size, !filtered, null, R.string.h_chip_all) {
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
        addChip(box, t.name + " · " + (counts[t] ?: 0), sel, dot(this, t.color), R.string.h_tags) {
            tagFilter = if (sel) Tags.replaced(tagFilter, t.name, null) else tagFilter + t.name
            render()
        }.setOnLongClickListener { TagDialogs.menu(this, t.name); true }
    }
    if (restore == null) addChip(box, getString(R.string.tg_add), false, null, R.string.h_tags) { TagDialogs.edit(this, null) }
}

/**
 * The row under the tags: apps with a note, and the ratings that [apps] have, the best first. Several ratings add up, the
 * other filters narrow the list. Hidden if there are neither notes nor ratings.
 */
private fun MainActivity.renderReviews(row: HorizontalScrollView, apps: List<AppInfo>) {
    val box = row.getChildAt(0) as LinearLayout
    box.removeAllViews()
    if (apps.isEmpty()) { row.visibility = View.GONE; return }   // still loading: the filter stays as it was
    val book = ReviewStore.book(this)
    val noted = apps.count { book.note(it.pkg).isNotEmpty() }
    val counts = apps.groupingBy { book.rate(it.pkg) }.eachCount().filterKeys { it > 0 }
    // the last such app is gone: without its chip the filter could not be taken off
    if (noted == 0) onlyNotes = false
    rateFilter = rateFilter intersect counts.keys
    row.visibility = if (noted == 0 && counts.isEmpty()) View.GONE else View.VISIBLE
    if (noted > 0) {
        val icon = getDrawable(R.drawable.ic_note)!!.mutate().apply { setTint(Ui.TEXT2); setBounds(0, 0, dp(16f), dp(16f)) }
        addChip(box, getString(R.string.note_section) + " · " + noted, onlyNotes, icon, R.string.h_chip_note) { onlyNotes = !onlyNotes; render() }
    }
    for (rate in counts.keys.sortedDescending()) {
        val sel = rate in rateFilter
        addChip(box, Stars.short(rate) + " · " + counts[rate], sel, null, R.string.h_chip_rate) {
            rateFilter = if (sel) rateFilter - rate else rateFilter + rate
            render()
        }.apply {
            val star = text.indexOf(Stars.short(rate))
            text = SpannableString(text).apply { setSpan(ForegroundColorSpan(Stars.gold), star, star + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
            // TalkBack reads this instead of the star and the check mark
            contentDescription = getString(R.string.rt_n, rate, Reviews.MAX_RATE) + " · " + counts[rate]
            isSelected = sel
        }
    }
}
