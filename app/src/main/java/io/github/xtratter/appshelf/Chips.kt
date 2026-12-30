package io.github.xtratter.appshelf

import io.github.xtratter.uikit.Expressive
import io.github.xtratter.uikit.Haptics
import io.github.xtratter.uikit.Help
import android.content.Context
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

/** All rows of filters for [apps]: the sources with «All», «Left out», «Updates» and «APK without a link», the tags, and notes with ratings. */
internal fun MainActivity.renderChips(apps: List<AppInfo>, memo: RenderMemo) {
    chipsBox.removeAllViews()
    renderTags(tagsRow, apps)
    renderReviews(reviewsRow, apps)
    if (apps.isEmpty()) return
    val counts = apps.groupingBy { it.source }.eachCount().entries.sortedByDescending { it.value }
    if (filter != null && counts.none { it.key == filter }) filter = null
    // the last such app is put back: without its chip the filter could not be taken off
    val out = if (restore == null) prefs.excluded.let { excl -> apps.count { it.pkg in excl } } else 0
    if (out == 0) onlyLeftOut = false
    fun chip(label: String, sel: Boolean, dot: Int?, help: Int, onClick: () -> Unit) = addChip(chipsBox, label, sel, dot?.let { dot(this, it) }, help, onClick)
    chip(getString(R.string.all) + " · " + apps.size, !filtered, null, R.string.h_chip_all) {
        clearFilters(); render()
    }
    if (out > 0) chip(getString(R.string.out_chip) + " · " + out, onlyLeftOut, null, 0) {
        onlyLeftOut = !onlyLeftOut; render()
    }.setOnLongClickListener { SaveChoice.pickLeftOut(this); true }
    // updates from GitHub come before the sources, if there are any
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
 * After them, a chip for the apps without tags. Hidden while there are no tags. For an opened list it has only the tags of its apps.
 */
internal fun MainActivity.renderTags(row: HorizontalScrollView, apps: List<AppInfo>) {
    val box = row.getChildAt(0) as LinearLayout
    box.removeAllViews()
    if (apps.isEmpty()) { row.visibility = View.GONE; return }   // still loading: the filter stays as it was
    if (TagStore.tellDamaged(this)) TagDialogs.damaged(this)
    val counts = tagCounts(apps)
    val tags = TagStore.book(this).tags.filter { restore == null || it in counts }
    tagFilter = tagFilter.filterTo(LinkedHashSet()) { f -> tags.any { Tags.same(it.name, f) } }
    // the last such app has got a tag, or there are no tags any more: without the chip the filter could not be taken off
    val without = if (tags.isEmpty()) 0 else TagStore.book(this).let { b -> apps.count { b.of(it.pkg).isEmpty() } }
    if (without == 0) untagged = false
    row.visibility = if (tags.isEmpty()) View.GONE else View.VISIBLE
    if (tags.isEmpty()) return
    for (t in tags) {
        val sel = tagFilter.any { Tags.same(it, t.name) }
        addChip(box, t.name + " · " + (counts[t] ?: 0), sel, dot(this, t.color), R.string.h_tags) {
            tagFilter = if (sel) Tags.replaced(tagFilter, t.name, null) else tagFilter + t.name
            render()
        }.setOnLongClickListener { TagDialogs.menu(this, t.name); true }
    }
    if (without > 0) addChip(box, getString(R.string.tg_without) + " · " + without, untagged, null, R.string.h_chip_untagged) {
        untagged = !untagged; render()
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
        val icon = getDrawable(R.drawable.ic_note)!!.mutate().apply { setTint(if (onlyNotes) onSelected else Ui.TEXT2); setBounds(0, 0, dp(16f), dp(16f)) }
        addChip(box, getString(R.string.note_section) + " · " + noted, onlyNotes, icon, R.string.h_chip_note) { onlyNotes = !onlyNotes; render() }
    }
    for (rate in counts.keys.sortedDescending()) {
        val sel = rate in rateFilter
        addChip(box, Stars.short(rate) + " · " + counts[rate], sel, null, R.string.h_chip_rate) {
            rateFilter = if (sel) rateFilter - rate else rateFilter + rate
            render()
        }.apply {
            val star = text.indexOf(Stars.short(rate))
            if (!sel) text = SpannableString(text).apply { setSpan(ForegroundColorSpan(Stars.gold), star, star + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
            // TalkBack reads this instead of the star
            contentDescription = getString(R.string.rt_n, rate, Reviews.MAX_RATE) + " · " + counts[rate]
        }
    }
}
