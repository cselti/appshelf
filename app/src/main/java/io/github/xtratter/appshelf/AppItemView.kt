package io.github.xtratter.appshelf

import io.github.xtratter.uikit.Expressive
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.format.Formatter
import android.view.View
import java.text.DateFormatSymbols

/** How much a list row shows, in the order of the «List view» window; [about] says what. */
enum class RowStyle(val title: Int, val about: Int) {
    COMPACT(R.string.rs_compact, R.string.rs_compact_about),
    NORMAL(R.string.rs_normal, R.string.rs_normal_about),
    DETAILED(R.string.rs_detailed, R.string.rs_detailed_about),
}

/** A value in the strip of a detailed row: what the list can be sorted by, or the version ([order] is null), and its [name]. Empty — not known. */
class Fact(val order: AppOrder?, val value: String, val name: Int = order?.chip ?: R.string.d_version)

/**
 * What only a detailed row shows: the [facts], the same ones for all rows of a list; where to download the app ([link], empty — nowhere;
 * [moreLinks] — how many there are besides); and whether there is a copy of its APK ([backup]).
 */
class Details(val facts: List<Fact>, val link: String, val moreLinks: Int, val backup: Boolean) {
    val more get() = if (moreLinks > 0) " +$moreLinks" else ""
}

/** What a list row shows. All of it is text already, so that scrolling computes nothing, except for [details]. */
class Row(
    val app: AppInfo,
    val source: String,
    /** What the list is sorted by, a date or the size of the APK files; for the order by name the install date, or when the app was uninstalled. Empty — not known, or in the [details]. */
    val value: String,
    /** Режим восстановления: null — обычный список, true/false — установлено ли сейчас. */
    val installed: Boolean? = null,
    /** Не входит в сохраняемый список (пользователь исключил). */
    val excluded: Boolean = false,
    /** Режим восстановления: откуда поставить по ссылке («GitHub»); null — ссылок нет, из магазина. */
    val link: String? = null,
    /** The user's note: only [RowStyle.DETAILED] has the text, the others an icon that there is one. TalkBack always reads it. */
    val note: String = "",
    /** Отмечена в режиме выбора нескольких приложений. */
    val selected: Boolean = false,
    /** Есть обновление на GitHub: новая версия («1.11»). */
    val update: String? = null,
    /** The user's tags of the app. */
    val tags: List<Tag> = emptyList(),
    /** The user's rating, 1 to 5 stars; 0 — not rated. */
    val rate: Int = 0,
    /** Marked by the user as a favourite. */
    val favorite: Boolean = false,
    /** The size of the APK files, only for [RowStyle.NORMAL]; empty — not known, or the [value] is the size already. */
    val size: String = "",
    /** The order of the list. In all but the one by name, the [value] takes the place of the version where the first line has something else. */
    val order: AppOrder = AppOrder.NAME,
    val style: RowStyle = RowStyle.NORMAL,
    details: () -> Details = { Details(emptyList(), "", 0, false) },
) {
    /** An app that is not on the phone any more, in the list of this phone: [installed] is false then. */
    val gone get() = app.uninstalled > 0
    /** Does the first line have something else than the [value]: an update, the state in an opened list, or that the app is archived? */
    val told get() = update != null || app.archived || installed != null && !gone

    /** Only for [RowStyle.DETAILED]. Made when the row comes on the screen: dates and links of a long list would slow down every redraw of it. */
    val details by lazy(LazyThreadSafetyMode.NONE) { if (style == RowStyle.DETAILED) details() else null }

    /** Expressive: первая и последняя строка своей буквы — у группы крупные внешние углы, внутри мелкие. */
    var groupTop = true
    var groupBottom = true
}

/**
 * A list row, a glass card: the icon; name and date or size; package and version; source, tags, note icon, rating and heart. How much of
 * it is shown depends on [Row.style]: a detailed row has all tags, and below them, across the whole card, a strip of facts instead of the
 * values on the right, the text of the note, and a line with the link and the mark of an APK copy. An uninstalled app has a letter for
 * its icon and a muted name, like a missing one of an opened list; if it is only archived, Android still has the icon.
 * Drawn entirely in onDraw, without nested views, so that a long list scrolls smoothly.
 */
class AppItemView(ctx: Context) : View(ctx) {
    private fun dp(v: Float) = Ui.dp(context, v)
    private val padH = dp(12f)
    /** Крупный шрифт в настройках: вертикальные размеры строки растут вместе с ним, чтобы строки текста не налезали друг на друга. */
    private val grow get() = 1f + (context.resources.configuration.fontScale.coerceIn(1f, 1.8f) - 1f) * 0.7f
    private val card = RectF()
    private val glass = GlassDrawable(ctx, 22f)
    private val groupRect = RectF()
    private val groupPath = android.graphics.Path()
    private val titleP = Ui.textPaint(ctx, 16f, Ui.medium, Ui.TEXT)
    private val pkgP = Ui.textPaint(ctx, 12.5f, Ui.regular, Ui.TEXT2)
    private val dateP = Ui.textPaint(ctx, 12f, Ui.regular, Ui.TEXT3).apply { textAlign = Paint.Align.RIGHT }
    private val pillP = Ui.textPaint(ctx, 11.5f, Ui.medium)
    private val factNameP = Ui.textPaint(ctx, 11f, Ui.regular, Ui.TEXT2)
    private val factP = Ui.textPaint(ctx, 13f, Ui.medium, Ui.TEXT)
    private val letterP = Ui.textPaint(ctx, 18f, Ui.medium, Ui.TEXT).apply { textAlign = Paint.Align.CENTER }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bmpP = Paint(Paint.FILTER_BITMAP_FLAG)
    /** Icons are loaded in this size; the compact row draws them smaller. */
    private val iconSize = dp(44f).toInt()
    private val noteIcon = ctx.getDrawable(R.drawable.ic_note)!!.mutate()
    private val heartIcon = ctx.getDrawable(R.drawable.ic_heart)!!.mutate()
    private val linkIcon by lazy { ctx.getDrawable(R.drawable.ic_link)!!.mutate() }
    private val backupIcon by lazy { ctx.getDrawable(R.drawable.ic_backup)!!.mutate() }
    private val dst = Rect()
    private val r = RectF()
    /** The source and the tags as they fit, and where the tags stand, from [textLeft] on; those without a place are «+N». */
    private var source = ""
    private var tagTexts = emptyList<String>()
    private var tagPlaces = emptyList<RowLayout.Place>()
    /** The columns of the facts, from [cardLeft] on; empty — nothing is known. */
    private var columns = emptyList<Float>()
    /** The text of the note of a detailed row; null — there is none. */
    private var noteText: StaticLayout? = null
    /** Where the facts, the note and the last line of a detailed row start. */
    private var factsTop = 0f
    private var noteTop = 0f
    private var lastTop = 0f
    /** The version, shortened to what people compare. */
    private var brief = ""

    var row: Row? = null
        set(v) {
            field = v
            // строка рисуется на холсте — без этого TalkBack ничего не прочитает
            contentDescription = v?.let { r ->
                // by name, the date of an uninstalled app is that of the uninstall
                val order = if (r.gone && r.order == AppOrder.NAME) AppOrder.UNINSTALLED else r.order
                listOfNotNull(r.app.label, if (r.gone) context.getString(if (r.app.archived) R.string.d_archived else R.string.d_uninstalled)
                    else r.installed?.let { context.getString(if (it) R.string.st_installed else R.string.st_not_installed) },
                    r.app.versionName.takeIf { it.isNotBlank() },
                    if (order != AppOrder.NAME && r.value.isNotEmpty()) context.getString(order.spoken) + " " + r.value else null,
                    if (r.size.isNotEmpty()) context.getString(R.string.d_size) + " " + r.size else null,
                    r.details?.facts?.filter { it.order != null && it.value.isNotEmpty() }?.joinToString(", ") { context.getString(it.order!!.spoken) + " " + it.value }
                        ?.takeIf { it.isNotEmpty() },
                    r.source,
                    r.tags.joinToString(", ") { it.name }.takeIf { it.isNotEmpty() },
                    if (r.rate > 0) context.getString(R.string.rt_n, r.rate, Reviews.MAX_RATE) else null,
                    if (r.favorite) context.getString(R.string.fv_title) else null,
                    r.update?.let { "→ $it" }, r.note.takeIf { it.isNotBlank() }, r.details?.let { it.link + it.more }?.takeIf { it.isNotEmpty() },
                    if (r.details?.backup == true) context.getString(R.string.bk_row) else null).joinToString(", ")
            }
            brief = v?.let { Updates.brief(it.app.versionName) }.orEmpty()
            requestLayout()   // the height depends on the row
            invalidate()
        }

    /** Where the texts of a row start and end. */
    private val textLeft get() = cardLeft + iconSize + dp(14f)
    /** Where the icon starts, and what stands below it in a detailed row. */
    private val cardLeft get() = padH + dp(14f)
    private fun textRight(w: Int) = w - padH - dp(16f)
    /** Of the note icon and the heart. */
    private val iconMark get() = pillP.textSize * 1.2f
    /** The third line, with the source: where it ends, and how high it is. */
    private val pillsBottom get() = dp(4f) + dp(72f) * grow
    private val pillH get() = dp(20f) * grow
    /** A row of three lines: below them there is as much space as above the name. */
    private val threeLines get() = pillsBottom + dp(11f) + dp(4f)

    /** Columns must stand at the same place in all rows, so they are made for the widest values and not for those of the row. */
    private val versionW by lazy { factP.measureText("2028.88.8") }
    private val dateW by lazy { DateFormatSymbols.getInstance().shortMonths.maxOf { factP.measureText("28 $it 2028") } }
    private val goneW by lazy { DateFormatSymbols.getInstance().shortMonths.maxOf { factP.measureText(context.getString(R.string.gn_by, "28 $it 2028")) } }
    private val sizeW by lazy { factP.measureText(Formatter.formatShortFileSize(context, 888_000_000)) }
    private fun widest(f: Fact) = maxOf(factNameP.measureText(context.getString(f.name)), when (f.order) {
        null -> versionW
        AppOrder.SIZE -> sizeW
        AppOrder.UNINSTALLED -> goneW
        else -> dateW
    })

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val rw = row
        if (rw != null && rw.style != RowStyle.COMPACT) placePills(rw, textRight(w) - textLeft)
        val details = rw?.details
        val h = when {
            details != null -> placeDetails(rw, details, textRight(w) - cardLeft)
            rw?.style == RowStyle.COMPACT -> dp(52f) * grow
            else -> threeLines
        }
        setMeasuredDimension(w, h.toInt())
    }

    /** Fit the source and the tags into [room]: on one line, in a detailed row on up to [TAG_LINES]. */
    private fun placePills(rw: Row, room: Float) {
        val lines = if (rw.style == RowStyle.DETAILED) TAG_LINES else 1
        val end = room - marksWidth(rw)
        source = Ui.ellipsize(pillP, rw.source, end - dp(26f) - if (rw.tags.isEmpty() || lines > 1) 0f else dp(34f))   // and for «+N»
        val texts = rw.tags.mapTo(ArrayList()) { Ui.ellipsize(pillP, it.name, dp(112f) - dp(16f)) }
        fun width(i: Int) = pillP.measureText(texts[i]) + dp(16f)
        tagPlaces = RowLayout.tags(texts.indices.map { width(it) }, pillP.measureText(source) + dp(26f) + dp(6f), end, room, lines, dp(6f), dp(52f),
            { pillP.measureText("+$it") }) { i, free -> texts[i] = Ui.ellipsize(pillP, rw.tags[i].name, free - dp(16f)); width(i) }
        tagTexts = texts
    }

    /** Set where the parts of a detailed row below its source and tags stand, in the [room] of the whole card, and return the height of the row. */
    private fun placeDetails(rw: Row, d: Details, room: Float): Float {
        var y = pillsBottom + (tagPlaces.lastOrNull()?.line ?: 0) * (pillH + dp(6f))
        columns = if (d.facts.all { it.value.isEmpty() }) emptyList() else RowLayout.columns(d.facts.map { widest(it) }, dp(8f), dp(48f), room)
        if (columns.isNotEmpty()) {
            factsTop = y + dp(12f)
            val lines = (d.facts.size + columns.size - 1) / columns.size
            y = factsTop + lines * factH + (lines - 1) * dp(8f)
        }
        noteText = if (rw.note.isEmpty()) null else {
            // a note may be very long: only what can fit in three lines of the widest screens is measured
            val text = (if (rw.note.length > 1000) ListFile.cut(rw.note, 1000) + "…" else rw.note).replace('\n', ' ')
            StaticLayout.Builder.obtain(text, 0, text.length, TextPaint(pkgP), (room - iconMark - dp(6f)).toInt().coerceAtLeast(1))
                .setMaxLines(3).setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false).build().also { noteTop = y + dp(10f); y = noteTop + it.height }
        }
        if (d.link.isNotEmpty() || d.backup) { lastTop = y + dp(8f); y = lastTop + pkgP.fontSpacing }
        return y + dp(13f) + dp(4f)
    }

    /** The height of a fact, its name and the value. */
    private val factH get() = factNameP.fontSpacing + factP.fontSpacing

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        card.set(padH, dp(4f), w - padH, h - dp(4f))
        glass.setBounds(card.left.toInt(), card.top.toInt(), card.right.toInt(), card.bottom.toInt())
    }

    override fun onDraw(c: Canvas) {
        val rw = row ?: return
        val a = rw.app
        if (Ui.EXPRESSIVE) {
            // группа строк одной буквы: крупные внешние углы, мелкие внутренние, зазор 2 dp
            groupRect.set(card.left, if (rw.groupTop) dp(4f) else dp(1f), card.right, height - if (rw.groupBottom) dp(4f) else dp(1f))
            Expressive.groupPath(groupPath, groupRect, rw.groupTop, rw.groupBottom, dp(26f), dp(6f))
            fill.color = Ui.surfaceContainer
            c.drawPath(groupPath, fill)
            if (rw.selected) { fill.color = Ui.withAlpha(Ui.primary, 0.22f); c.drawPath(groupPath, fill) }
        } else {
            glass.draw(c)
            if (rw.selected) {
                // отмеченная строка: подсветка цветом темы
                fill.color = Ui.withAlpha(Ui.primary, 0.16f)
                c.drawRoundRect(card, dp(22f), dp(22f), fill)
            }
        }

        // значок или буква на цветном кружке (для приложений, которых на телефоне нет)
        val compact = rw.style == RowStyle.COMPACT
        val size = if (compact) dp(34f).toInt() else iconSize
        val details = rw.details
        val mid = if (details == null) card.centerY() else threeLines / 2   // next to the usual three lines, not to what is below
        val left = card.left + dp(14f)
        val top = mid - size / 2f
        val icon = if (rw.installed == false && !a.archived) null else Icons.get(context, a.pkg, iconSize) { invalidate() }
        if (icon != null) {
            dst.set(left.toInt(), top.toInt(), left.toInt() + size, top.toInt() + size)
            c.drawBitmap(icon, null, dst, bmpP)
        } else {
            fill.color = Ui.withAlpha(a.source.color, if (rw.installed == false) 0.35f else 0.55f)
            c.drawCircle(left + size / 2f, mid, size / 2f, fill)
            letterP.color = Ui.TEXT
            c.drawText(ListFile.initial(a.label), left + size / 2f,
                mid - (letterP.ascent() + letterP.descent()) / 2, letterP)
        }

        if (rw.selected) {
            // галочка на значке
            val cx = left + size - dp(4f); val cy = top + size - dp(4f)
            fill.color = Ui.primary
            c.drawCircle(cx, cy, dp(10f), fill)
            letterP.color = Ui.ON_ACCENT
            val ts = letterP.textSize
            letterP.textSize = Ui.sp(context, 12f)
            c.drawText("✓", cx, cy - (letterP.ascent() + letterP.descent()) / 2, letterP)
            letterP.textSize = ts
        }

        val x = textLeft
        val right = textRight(width)

        // at the top right: the date or size (a detailed row has them below), or an update, or that the app is archived, or in an opened list whether it is installed
        val status: String
        when {
            !rw.told -> { status = rw.value; dateP.color = Ui.TEXT3 }
            // есть обновление на GitHub — «с какой версии → на какую»
            rw.installed == null -> { status = Ui.versionShort(a.versionName) + " → " + rw.update; dateP.color = Ui.primary }
            a.archived -> { status = context.getString(R.string.st_archived); dateP.color = Ui.primary }
            rw.installed -> { status = context.getString(R.string.st_installed); dateP.color = Ui.OK }
            else -> { status = rw.link?.let { "$it ›" } ?: context.getString(R.string.st_missing); dateP.color = Ui.primary }
        }
        if (compact) return drawLine(c, rw, left + size + dp(12f), right, status)
        val y1 = card.top + dp(24f) * grow
        c.drawText(status, right, y1, dateP)
        val statusW = if (status.isEmpty()) 0f else dateP.measureText(status) + dp(10f)

        titleP.color = if (rw.installed == false) Ui.TEXT2 else Ui.TEXT
        c.drawText(Ui.ellipsize(titleP, a.label, right - x - statusW), x, y1, titleP)
        // second line: the package and at the end the size and the version, unless it is above in «→». If the first line has
        // something else than the value that the list is sorted by, that value is here and not the version, unless it is not known.
        // A detailed row has all of them below
        val y2 = y1 + dp(19f) * grow
        val last = when {
            details != null -> ""
            rw.order != AppOrder.NAME && rw.value.isNotEmpty() && rw.told -> rw.value
            rw.update == null || rw.installed != null -> brief
            else -> ""
        }
        // the size only if enough of the package can still be read (large font, narrow screen, long version)
        val sized = listOf(rw.size, last).filter { it.isNotEmpty() }.joinToString(" · ")
        val below = if (dateP.measureText(sized) + dp(10f) <= (right - x) * 0.7f) sized else last
        val belowW = if (below.isEmpty()) 0f else dateP.measureText(below) + dp(10f)
        if (below.isNotEmpty()) { dateP.color = Ui.TEXT3; c.drawText(below, right, y2, dateP) }
        c.drawText(Ui.ellipsize(pkgP, a.pkg, right - x - belowW), x, y2, pkgP)

        // third line: the source and the tags; on the right an icon if there is a note, the rating, and at the very end the heart
        val pillTop = y1 + dp(28f) * grow
        val ph = pillH
        r.set(x, pillTop, x + pillP.measureText(source) + dp(26f), pillTop + ph)
        drawMarks(c, rw, right, r.centerY())
        // the source: a coloured dot and its name
        fill.color = Ui.withAlpha(a.source.color, if (Ui.light) 0.14f else 0.20f)
        c.drawRoundRect(r, ph / 2, ph / 2, fill)
        fill.color = a.source.color
        c.drawCircle(x + dp(10f), r.centerY(), dp(3.5f), fill)
        pillP.color = Ui.TEXT
        c.drawText(source, x + dp(18f), r.centerY() - (pillP.ascent() + pillP.descent()) / 2, pillP)
        drawTags(c, rw.tags, x, pillTop)
        if (details != null) drawDetails(c, rw, details, right)
    }

    /** What a detailed row has below its source and tags, from [cardLeft] to [right]; [placeDetails] has set where. */
    private fun drawDetails(c: Canvas, rw: Row, d: Details, right: Float) {
        val x = cardLeft
        if (columns.isNotEmpty()) for ((i, f) in d.facts.withIndex()) {
            if (f.value.isEmpty()) continue
            val n = i % columns.size
            val left = x + columns[n]
            val room = (if (n < columns.lastIndex) x + columns[n + 1] - dp(5f) else right) - left   // a long version may come closer than the others
            val top = factsTop + i / columns.size * (factH + dp(8f))
            c.drawText(Ui.ellipsize(factNameP, context.getString(f.name), room), left, top - factNameP.ascent(), factNameP)
            factP.color = if (f.order == rw.order) Ui.primary else Ui.TEXT   // what the list is sorted by
            c.drawText(Ui.ellipsize(factP, f.value, room), left, top + factNameP.fontSpacing - factP.ascent(), factP)
        }
        noteText?.let {
            drawIcon(c, noteIcon, Ui.TEXT2, x, noteTop + it.getLineBottom(0) / 2f)
            c.save()
            c.translate(x + iconMark + dp(6f), noteTop)
            it.draw(c)
            c.restore()
        }
        // the last line: the mark of the copy always stays whole, and so does the number of the other links
        val base = lastTop - pkgP.ascent()
        val mid = lastTop + (pkgP.descent() - pkgP.ascent()) / 2
        val copy = context.getString(R.string.bk_row)
        var left = x
        if (d.link.isNotEmpty()) {
            drawIcon(c, linkIcon, Ui.TEXT2, left, mid)
            left += iconMark + dp(6f)
            val after = pkgP.measureText(d.more) + if (d.backup) dp(14f) + iconMark + dp(6f) + pkgP.measureText(copy) else 0f
            val link = Ui.ellipsize(pkgP, d.link, right - left - after) + d.more
            c.drawText(link, left, base, pkgP)
            left += pkgP.measureText(link) + dp(14f)
        }
        if (d.backup) {
            drawIcon(c, backupIcon, Ui.TEXT2, left, mid)
            c.drawText(copy, left + iconMark + dp(6f), base, pkgP)
        }
    }

    /**
     * The compact row between [x] and [right]: a dot of the source, the name, the note icon, the rating, the heart and the version, or
     * the value that the list is sorted by, or [status] if it says something else (an update, or the state in an opened list).
     */
    private fun drawLine(c: Canvas, rw: Row, x: Float, right: Float, status: String) {
        val mid = card.centerY()
        val name = x + dp(14f)
        // the name is more important than the version or the value; an update or «install» always stays
        val plain = !rw.told
        val last = if (plain && (rw.order == AppOrder.NAME || rw.value.isEmpty())) brief else status
        val w = dateP.measureText(last)
        val room = right - w - dp(10f) - marksWidth(rw) - name
        var end = right
        if (last.isNotEmpty() && (!plain || room >= minOf(titleP.measureText(rw.app.label), (right - name) * 0.45f))) {
            c.drawText(last, right, mid - (dateP.ascent() + dateP.descent()) / 2, dateP)
            end -= w + dp(10f)
        }
        end = drawMarks(c, rw, end, mid)
        fill.color = rw.app.source.color
        c.drawCircle(x + dp(4f), mid, dp(4f), fill)
        titleP.color = if (rw.installed == false) Ui.TEXT2 else Ui.TEXT
        c.drawText(Ui.ellipsize(titleP, rw.app.label, end - name), name, mid - (titleP.ascent() + titleP.descent()) / 2, titleP)
    }

    /** The room that [drawMarks] needs, with the space before the marks. */
    private fun marksWidth(rw: Row) = (if (rw.rate > 0) pillP.measureText(Stars.short(rw.rate)) + dp(7f) else 0f) +
        (iconMark + dp(7f)) * listOf(rw.note.isNotEmpty() && rw.style != RowStyle.DETAILED, rw.favorite).count { it }

    /** The icon of a note (a detailed row has its text), the rating and the heart, as in the app card, all ending at [right] and centred on [mid]; returns where the rest of the line must end. */
    private fun drawMarks(c: Canvas, rw: Row, right: Float, mid: Float): Float {
        var end = right
        if (rw.favorite) {
            end -= iconMark
            drawIcon(c, heartIcon, Heart.color, end, mid)
            end -= dp(7f)
        }
        if (rw.rate > 0) {
            val base = mid - (pillP.ascent() + pillP.descent()) / 2
            val stars = Stars.short(rw.rate)
            end -= pillP.measureText(stars)
            pillP.color = Stars.gold
            c.drawText(stars, end, base, pillP)
            end -= dp(7f)
        }
        if (rw.note.isNotEmpty() && rw.style != RowStyle.DETAILED) {
            end -= iconMark
            drawIcon(c, noteIcon, Ui.TEXT2, end, mid)
            end -= dp(7f)
        }
        return end
    }

    private fun drawIcon(c: Canvas, icon: Drawable, color: Int, x: Float, mid: Float) {
        val y = mid - iconMark / 2
        icon.setBounds(x.toInt(), y.toInt(), (x + iconMark).toInt(), (y + iconMark).toInt())
        icon.setTint(color)
        icon.draw(c)
    }

    /** The [tags] as tinted labels where [placePills] has put them, from [x] and [top] on; those without a place become «+N». */
    private fun drawTags(c: Canvas, tags: List<Tag>, x: Float, top: Float) {
        for ((i, p) in tagPlaces.withIndex()) {
            val y = top + p.line * (pillH + dp(6f))
            r.set(x + p.left, y, x + p.left + p.width, y + pillH)
            fill.color = Ui.withAlpha(tags[i].color, if (Ui.light) 0.24f else 0.36f)
            c.drawRoundRect(r, r.height() / 2, r.height() / 2, fill)
            pillP.color = Ui.TEXT
            c.drawText(tagTexts[i], r.left + dp(8f), r.centerY() - (pillP.ascent() + pillP.descent()) / 2, pillP)
        }
        if (tagPlaces.size == tags.size) return
        pillP.color = Ui.TEXT2
        c.drawText("+" + (tags.size - tagPlaces.size), r.right + dp(6f), r.centerY() - (pillP.ascent() + pillP.descent()) / 2, pillP)
    }

    private companion object {
        /** How many lines the source and the tags of a detailed row may take. */
        const val TAG_LINES = 3
    }
}
