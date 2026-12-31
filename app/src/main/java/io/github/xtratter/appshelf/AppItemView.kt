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
import android.view.View

/** How much a list row shows, in the order of the «List view» window; [about] says what. */
enum class RowStyle(val title: Int, val about: Int) {
    COMPACT(R.string.rs_compact, R.string.rs_compact_about),
    NORMAL(R.string.rs_normal, R.string.rs_normal_about),
    DETAILED(R.string.rs_detailed, R.string.rs_detailed_about),
}

/** Что показать в строке: всё уже переведено в текст, чтобы при прокрутке ничего не считать. */
class Row(
    val app: AppInfo,
    val source: String,
    /** What the list is sorted by, a date or the size of the APK files; for the order by name the install date. Empty — not known. */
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
    /** The size of the APK files, not for [RowStyle.COMPACT]; empty — not known, or the [value] is the size already. */
    val size: String = "",
    /** The order of the list. In all but the one by name, the [value] takes the place of the version where the first line has something else. */
    val order: AppOrder = AppOrder.NAME,
    val style: RowStyle = RowStyle.NORMAL,
) {
    /** Expressive: первая и последняя строка своей буквы — у группы крупные внешние углы, внутри мелкие. */
    var groupTop = true
    var groupBottom = true
}

/**
 * A list row, a glass card: the icon; name and date or size; package and version; source, tags, note icon, rating and heart. How much of
 * it is shown depends on [Row.style].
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
    private val letterP = Ui.textPaint(ctx, 18f, Ui.medium, Ui.TEXT).apply { textAlign = Paint.Align.CENTER }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bmpP = Paint(Paint.FILTER_BITMAP_FLAG)
    /** Icons are loaded in this size; the compact row draws them smaller. */
    private val iconSize = dp(44f).toInt()
    private val noteIcon = ctx.getDrawable(R.drawable.ic_note)!!.mutate()
    private val heartIcon = ctx.getDrawable(R.drawable.ic_heart)!!.mutate()
    private val dst = Rect()
    private val r = RectF()
    /** The text of the note under a detailed row; null — there is none. */
    private var noteText: StaticLayout? = null
    /** The version, shortened to what people compare. */
    private var brief = ""

    var row: Row? = null
        set(v) {
            field = v
            // строка рисуется на холсте — без этого TalkBack ничего не прочитает
            contentDescription = v?.let { r ->
                listOfNotNull(r.app.label, r.installed?.let { context.getString(if (it) R.string.st_installed else R.string.st_not_installed) },
                    r.app.versionName.takeIf { it.isNotBlank() },
                    if (r.order != AppOrder.NAME && r.value.isNotEmpty()) context.getString(r.order.spoken) + " " + r.value else null,
                    if (r.size.isNotEmpty()) context.getString(R.string.d_size) + " " + r.size else null, r.source,
                    r.tags.joinToString(", ") { it.name }.takeIf { it.isNotEmpty() },
                    if (r.rate > 0) context.getString(R.string.rt_n, r.rate, Reviews.MAX_RATE) else null,
                    if (r.favorite) context.getString(R.string.fv_title) else null,
                    r.update?.let { "→ $it" }, r.note.takeIf { it.isNotBlank() }).joinToString(", ")
            }
            brief = v?.let { Updates.brief(it.app.versionName) }.orEmpty()
            requestLayout()   // the height depends on the row
            invalidate()
        }

    /** Where the texts of a row start and end. */
    private val textLeft get() = padH + dp(14f) + iconSize + dp(14f)
    private fun textRight(w: Int) = w - padH - dp(16f)
    /** Of the note icon and the heart. */
    private val iconMark get() = pillP.textSize * 1.2f
    /** A row of three lines, normal or detailed without a note: below them there is as much space as above the name. */
    private val threeLines get() = dp(4f) + dp(72f) * grow + dp(11f) + dp(4f)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val rw = row
        noteText = if (rw?.style != RowStyle.DETAILED || rw.note.isEmpty()) null else {
            // a note may be very long: only what can fit in two lines of the widest screens is measured
            val text = (if (rw.note.length > 1000) ListFile.cut(rw.note, 1000) + "…" else rw.note).replace('\n', ' ')
            StaticLayout.Builder.obtain(text, 0, text.length, TextPaint(pkgP), (textRight(w) - textLeft - iconMark - dp(6f)).toInt().coerceAtLeast(1))
                .setMaxLines(2).setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false).build()
        }
        val h = when (rw?.style) {
            RowStyle.COMPACT -> dp(52f) * grow
            RowStyle.DETAILED -> threeLines + (noteText?.let { it.height + dp(6f) } ?: 0f)
            else -> threeLines
        }
        setMeasuredDimension(w, h.toInt())
    }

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
        val mid = if (noteText == null) card.centerY() else threeLines / 2   // next to the usual three lines, not to the note
        val left = card.left + dp(14f)
        val top = mid - size / 2f
        val icon = if (rw.installed == false) null else Icons.get(context, a.pkg, iconSize) { invalidate() }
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

        // at the top right: the date or size, or an update, or in an opened list whether the app is installed
        val status: String
        when (rw.installed) {
            // есть обновление на GitHub — «с какой версии → на какую»
            null -> if (rw.update != null) { status = Ui.versionShort(a.versionName) + " → " + rw.update; dateP.color = Ui.primary }
                else { status = rw.value; dateP.color = Ui.TEXT3 }
            true -> { status = context.getString(R.string.st_installed); dateP.color = Ui.OK }
            false -> { status = rw.link?.let { "$it ›" } ?: context.getString(R.string.st_missing); dateP.color = Ui.primary }
        }
        if (compact) return drawLine(c, rw, left + size + dp(12f), right, status)
        val y1 = card.top + dp(24f) * grow
        c.drawText(status, right, y1, dateP)
        val statusW = if (status.isEmpty()) 0f else dateP.measureText(status) + dp(10f)

        titleP.color = if (rw.installed == false) Ui.TEXT2 else Ui.TEXT
        c.drawText(Ui.ellipsize(titleP, a.label, right - x - statusW), x, y1, titleP)
        // second line: the package and at the end the size and the version, unless it is above in «→». If the first line has
        // something else than the value that the list is sorted by, that value is here and not the version, unless it is not known
        val y2 = y1 + dp(19f) * grow
        val last = when {
            rw.order != AppOrder.NAME && rw.value.isNotEmpty() && (rw.update != null || rw.installed != null) -> rw.value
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
        val ph = dp(20f) * grow
        r.set(x, pillTop, x, pillTop + ph)
        val end = drawMarks(c, rw, right, r.centerY())
        // the source: a coloured dot and its name
        val source = Ui.ellipsize(pillP, rw.source, end - x - dp(26f) - if (rw.tags.isEmpty()) 0f else dp(34f))   // and for «+N»
        r.right = x + pillP.measureText(source) + dp(26f)
        fill.color = Ui.withAlpha(a.source.color, if (Ui.light) 0.14f else 0.20f)
        c.drawRoundRect(r, ph / 2, ph / 2, fill)
        fill.color = a.source.color
        c.drawCircle(x + dp(10f), r.centerY(), dp(3.5f), fill)
        pillP.color = Ui.TEXT
        c.drawText(source, x + dp(18f), r.centerY() - (pillP.ascent() + pillP.descent()) / 2, pillP)
        drawTags(c, rw.tags, end)
        noteText?.let {
            val y = pillTop + ph + dp(6f)
            drawIcon(c, noteIcon, Ui.TEXT2, x, y + it.getLineBottom(0) / 2f)
            c.save()
            c.translate(x + iconMark + dp(6f), y)
            it.draw(c)
            c.restore()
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
        val plain = rw.installed == null && rw.update == null
        val last = if (plain && (rw.order == AppOrder.NAME || rw.value.isEmpty())) brief else status
        val w = dateP.measureText(last)
        val marks = (if (rw.rate > 0) pillP.measureText(Stars.short(rw.rate)) + dp(7f) else 0f) +
            (iconMark + dp(7f)) * listOf(rw.note.isNotEmpty(), rw.favorite).count { it }
        val room = right - w - dp(10f) - marks - name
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

    /** The icon of a note, the rating and the heart, as in the app card, all ending at [right] and centred on [mid]; returns where the rest of the line must end. */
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
        if (rw.note.isNotEmpty() && noteText == null) {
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

    /** Tags as tinted labels to the right of [r] (the source), up to [right]; those that do not fit become «+N». Moves [r] to the last one. */
    private fun drawTags(c: Canvas, tags: List<Tag>, right: Float) {
        val base = r.centerY() - (pillP.ascent() + pillP.descent()) / 2
        for ((i, t) in tags.withIndex()) {
            val left = r.right + dp(6f)
            val rest = "+" + (tags.size - i)
            val room = right - left - if (i < tags.lastIndex) pillP.measureText(rest) + dp(6f) else 0f
            val full = pillP.measureText(t.name) + dp(16f)
            if (room < minOf(full, dp(52f))) {
                pillP.color = Ui.TEXT2
                c.drawText(rest, left, base, pillP)
                r.right = left + pillP.measureText(rest)
                return
            }
            val name = Ui.ellipsize(pillP, t.name, minOf(room, dp(112f)) - dp(16f))
            r.set(left, r.top, left + pillP.measureText(name) + dp(16f), r.bottom)
            fill.color = Ui.withAlpha(t.color, if (Ui.light) 0.24f else 0.36f)
            c.drawRoundRect(r, r.height() / 2, r.height() / 2, fill)
            pillP.color = Ui.TEXT
            c.drawText(name, left + dp(8f), base, pillP)
        }
    }
}
