package io.github.xtratter.appshelf

import io.github.xtratter.uikit.Help
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.lang.ref.WeakReference

/**
 * The app card: the details, the user's rating, tags, note and links, and what can be done with the app. It is compact, so
 * that all of this fits on the screen at once.
 */
object DetailsDialog {
    /** The card opened last, if it is still there. */
    private var last = WeakReference<AppCard>(null)

    fun show(a: MainActivity, r: Row, source: String) = AppCard(a, r, source).let { last = WeakReference(it); it.show() }

    /** It is known now which copies there are: the card of an app that is not there has to offer its copy, even if it was opened before. */
    fun backupsRead() { last.get()?.backupsRead() }
}

private class AppCard(private val a: MainActivity, private val r: Row, private val source: String) {
    private val app = r.app
    /** Is the app on this phone? Only an app of an opened list or from the history may be missing. */
    private val installed = r.installed ?: true
    /** The user's own links, then those from the catalog. */
    private val links = LinkStore.forApp(a, app.pkg)
    /** A newer version on GitHub. */
    private val update = if (installed) Updates.available(a, app) else null
    /** The history of the app stands beside its dates, if there is room, or is one of the buttons. */
    private val history = HistoryStore.has(app.pkg)
    private var historyShown = false
    /** The copy of its APK, as far as it was known when the card was opened. */
    private val backup = a.backupFor(app.pkg)
    private val updateTo = update?.let { rel -> Updates.numbers(rel.tag).joinToString(".").ifEmpty { rel.tag } }

    private val kit = DialogKit(a)
    private fun px(v: Float) = kit.px(v)
    private val box = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(px(22f), px(22f), px(22f), px(4f))
        clipToPadding = false   // see DialogKit.wide
    }
    private val dialog = AlertDialog.Builder(a)
        .setView(ScrollView(a).apply { addView(box) })
        .setNegativeButton(R.string.close, null)
        .create()

    fun show() {
        val note = ReviewStore.book(a).note(app.pkg)
        head()
        details()
        box.addView(kit.divider())
        note(note)
        if (note.isNotEmpty() || links.isNotEmpty()) box.addView(kit.divider())   // two short lines need nothing between them
        links()
        box.addView(kit.divider())
        buttons()
        dialog.show()
        Ui.glassDialog(dialog)
        Ui.opaqueWithoutBlur(dialog)
    }

    fun backupsRead() {
        if (!installed && dialog.isShowing && a.backupFor(app.pkg) != backup) { dialog.dismiss(); DetailsDialog.show(a, r, source) }
    }

    /** Open the card again after something of the app was changed in another window. */
    private fun reopen() { a.refresh(); DetailsDialog.show(a, r, source) }

    // ---------- the app ----------

    /** Icon, name and package; below these the stars. */
    private fun head() {
        val head = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }
        val icon = if (installed || app.archived) Icons.get(a, app.pkg, px(56f)) {} else null
        head.addView(if (icon != null) ImageView(a).apply { setImageBitmap(icon) } else TextView(a).apply {
            text = ListFile.initial(app.label)
            gravity = Gravity.CENTER
            textSize = 22f
            typeface = Ui.medium
            setTextColor(Ui.TEXT)
            background = Ui.pill(a, Ui.withAlpha(app.source.color, 0.5f))
        }, LinearLayout.LayoutParams(px(56f), px(56f)))
        head.addView(LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(14f), 0, 0, 0)
            addView(TextView(a).apply {
                text = app.label; textSize = 20f; typeface = Ui.medium; setTextColor(Ui.TEXT)
                maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            })
            addView(TextView(a).apply {
                text = app.pkg; textSize = 13f; setTextColor(Ui.TEXT2); maxLines = 2
                ellipsize = TextUtils.TruncateAt.MIDDLE; setTextIsSelectable(true)
            })
            // moved by the empty part of the first star's touch area, so that the star starts where the texts do
            addView(Stars.picker(a, app.pkg), LinearLayout.LayoutParams(-1, -2).apply { marginStart = -px(Stars.EDGE) })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        box.addView(head, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(8f) })
    }

    /** Lines of a name and a value; the last one, the tags, can be changed. */
    private fun details() {
        // with a large font the longest name needs more than the usual width, or it would be split
        val longest = Ui.textPaint(a, 13.5f).run { NAMES.maxOf { measureText(a.getString(it)) } }
        val names = maxOf(px(110f), longest.toInt() + px(10f))
        fun name(label: Int) = TextView(a).apply { setText(label); textSize = 13.5f; setTextColor(Ui.TEXT2) }
        fun line(label: Int, value: String, to: LinearLayout = box) {
            if (value.isBlank()) return
            to.addView(LinearLayout(a).apply {
                setPadding(0, px(4f), 0, px(4f))
                addView(name(label), LinearLayout.LayoutParams(names, -2))
                addView(TextView(a).apply { text = value; textSize = 13.5f; setTextColor(Ui.TEXT); setTextIsSelectable(true) },
                    LinearLayout.LayoutParams(0, -2, 1f))
            })
        }
        val version = listOf(app.versionName, app.versionCode.takeIf { it > 0 }?.let { "($it)" }.orEmpty()).joinToString(" ").trim()
        // on one line with the size: a line of its own would make the card too high for some phones
        val sized = listOf(version, Ui.apkSize(a, app)).filter { it.isNotEmpty() }.joinToString(" · ")
        line(R.string.d_source, source)
        if (app.installer.isNotEmpty() && app.source != Source.OTHER) line(R.string.d_installer, app.installer)
        line(R.string.d_version, if (updateTo == null) sized else "$sized → $updateTo".trim())
        val dates = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        line(R.string.d_installed, a.dateText(app.firstInstall), dates)
        if (app.updated) line(R.string.d_updated, a.dateText(app.lastUpdate), dates)
        if (app.uninstalled > 0) line(if (app.archived) R.string.d_archived else R.string.d_uninstalled, a.dateText(app.uninstalled).let { if (app.noticed) a.getString(R.string.hi_noticed_on, it) else it }, dates)
        dates(dates)
        if (app.system) line(R.string.d_type, a.getString(R.string.d_system))
        if (r.installed != null && app.uninstalled == 0L) line(R.string.d_status, a.getString(if (installed) R.string.st_installed else R.string.st_missing))

        val tags = TagStore.book(a).of(app.pkg)
        box.addView(kit.wide(LinearLayout(a).apply {
            // the padding makes even one line high enough to tap; many tags take several lines, and the name stands at the first
            addView(name(R.string.tg_title).apply { setPadding(0, px(11f), 0, px(11f)) }, LinearLayout.LayoutParams(names, -2))
            addView(TextView(a).apply {
                text = if (tags.isEmpty()) "+ " + a.getString(R.string.tg_card_add) else SpannableStringBuilder().apply {
                    for (t in tags) {
                        if (isNotEmpty()) append("   ")
                        append("●", ForegroundColorSpan(t.color), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        append("\u00A0" + t.name.replace(' ', '\u00A0'))   // a name is not split between lines
                    }
                }
                textSize = 13.5f; setLineSpacing(0f, 1.15f)
                setTextColor(if (tags.isEmpty()) Ui.primary else Ui.TEXT)
                setPadding(0, px(11f), 0, px(11f))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            Help.attach(this, R.string.tg_title, R.string.h_card_tags)
        }) { dialog.dismiss(); TagDialogs.pick(a, setOf(app.pkg), app.label) { reopen() } })
    }

    /** The lines with the dates and, beside them, «History ›»: it needs no line of its own. */
    private fun dates(lines: LinearLayout) {
        if (lines.childCount == 0) return
        historyShown = history && kit.roomy
        if (!historyShown) { box.addView(lines); return }
        box.addView(LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = px(40f)   // one line is too low to tap
            addView(lines, LinearLayout.LayoutParams(0, -2, 1f))
            addView(TextView(a).apply {
                text = a.getString(R.string.hi_title) + " ›"
                textSize = 13.5f; setTextColor(Ui.primary)
                gravity = Gravity.CENTER
                minHeight = px(40f)
                setPadding(px(12f), 0, px(8f), 0)
                background = Ui.ripple(a, 12f)
                contentDescription = a.getString(R.string.hi_title)
                Help.attach(this, R.string.hi_title, R.string.h_card_history)
                setOnClickListener { dialog.dismiss(); openHistory() }
            }, LinearLayout.LayoutParams(-2, -1).apply { marginEnd = -px(8f) })   // the ripple is wider than the text, see DialogKit.wide
        })
    }

    private fun openHistory() = HistoryDialog.show(a, app.pkg, app.label)

    // ---------- the note and the links ----------

    private fun title(text: Int) = box.addView(TextView(a).apply {
        setText(text); textSize = 15f; typeface = Ui.medium; setTextColor(Ui.primary)
        setPadding(0, px(6f), 0, px(2f))
    })

    /** «+ …»: what the user can add. */
    private fun add(text: Int, help: Int, click: () -> Unit) = box.addView(kit.wide(TextView(a).apply {
        this.text = "+ " + a.getString(text)
        textSize = 15f; setTextColor(Ui.primary)
        gravity = Gravity.CENTER_VERTICAL
        minHeight = px(40f)
        Help.attach(this, text, help)
    }, click))

    private fun note(note: String) {
        val edit = { dialog.dismiss(); NoteDialog.show(a, app.pkg, app.label) { reopen() } }
        if (note.isEmpty()) return add(R.string.note_add, R.string.h_note, edit)
        title(R.string.note_section)
        box.addView(kit.wide(TextView(a).apply {
            text = note
            textSize = 14f; setLineSpacing(0f, 1.15f); setTextColor(Ui.TEXT)
            setPadding(0, px(4f), 0, px(8f))
            Help.attach(this, R.string.note_section, R.string.h_note)
        }, edit))
    }

    private fun links() {
        if (links.isNotEmpty()) title(R.string.lk_section)
        for ((l, fromCatalog) in links) link(l, fromCatalog)
        add(R.string.lk_add, R.string.h_link_add) { change(null) }
    }

    /** The window for the user's own link [l]; null — a new one. */
    private fun change(l: Link?) { dialog.dismiss(); LinkEditDialog.show(a, app.pkg, app.label, l) { reopen() } }

    /** The name of a link and where it leads, on one line if there is room; the user's own one has a pencil to change it. */
    private fun link(l: Link, fromCatalog: Boolean) {
        val name = LinkStore.name(a, l)
        val texts = LinearLayout(a).apply {
            if (!kit.roomy) orientation = LinearLayout.VERTICAL
            else isBaselineAligned = true
            addView(TextView(a).apply {
                text = "$name ›"; textSize = 15f; setTextColor(Ui.TEXT)
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END; maxWidth = px(150f)
            })
            addView(TextView(a).apply {
                text = Links.short(l.url) + if (fromCatalog) " · " + a.getString(R.string.lk_from_catalog) else ""
                textSize = 12.5f; setTextColor(Ui.TEXT2)
                maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE
            }, if (kit.roomy) LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = px(10f) } else LinearLayout.LayoutParams(-1, -2))
        }
        box.addView(kit.wide(LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = px(40f)
            addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
            if (fromCatalog) return@apply
            addView(kit.icon(R.drawable.ic_edit, Ui.TEXT2, 40f).apply {
                setPadding(px(11f), px(11f), px(11f), px(11f))
                background = Ui.ripple(a, 100f)
                contentDescription = a.getString(R.string.lk_change, name)
                setOnClickListener { change(l) }
            })
            setOnLongClickListener { change(l); true }
        }) { LinkStore.open(a, l, app.pkg, app.label) }.apply {
            if (!fromCatalog) setPadding(paddingLeft, 0, 0, 0)   // the pencil stands at the edge, like the other texts
        })
    }

    // ---------- the buttons ----------

    private class Button(val icon: Int, val text: String, val help: Int, val run: () -> Unit)

    private fun buttons() {
        val b = if (installed) CardActions.installed(ownList = r.installed == null, launchable = a.packageManager.getLaunchIntentForPackage(app.pkg) != null,
                leftOut = a.isExcluded(app.pkg), update = update != null, system = app.system, self = app.pkg == a.packageName,
                history = history && !historyShown)
            else CardActions.missing(link = links.isNotEmpty(), backup = backup != null, fresh = a.backupToRestore(app) != null,
                history = history && !historyShown, gone = app.uninstalled > 0 && a.restore == null && a.prefs.showUninstalled, forgotten = HistoryStore.isForgotten(app.pkg))
        b.main?.let { main(button(it)) }
        val beside = kit.roomy && b.icons.isNotEmpty()
        if (beside) {
            val sp = tileText(b.icons.map { button(it).text })
            box.addView(LinearLayout(a).apply {
                for (action in b.icons) button(action).let { t ->
                    addView(kit.tile(t.icon, t.text, sp) { dialog.dismiss(); t.run() }.apply { finish(action, t) }, LinearLayout.LayoutParams(0, -1, 1f))
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { marginStart = -px(TILES_WIDER); marginEnd = -px(TILES_WIDER) })
            box.addView(kit.divider())
        }
        for (action in if (beside) b.lines else b.icons + b.lines) button(action).let { t ->
            box.addView(kit.line(t.icon, t.text, danger = action == CardAction.UNINSTALL || action == CardAction.FORGET && a.prefs.forgetScope != ForgetScope.LIST) { dialog.dismiss(); t.run() }.apply { finish(action, t) })
        }
    }

    private fun LinearLayout.finish(action: CardAction, b: Button) {
        if (b.help != 0) Help.attach(this, b.text, a.getString(b.help))
        if (action == CardAction.FAVORITE) Heart.toggle(a, app.pkg, this)
    }

    /** The size for the [texts] of the buttons side by side: smaller than usual if a word would be split between two lines. */
    private fun tileText(texts: List<String>): Float {
        // the window is at least as wide as its theme says
        val screen = a.resources.displayMetrics
        val attr = if (screen.widthPixels < screen.heightPixels) android.R.attr.windowMinWidthMinor else android.R.attr.windowMinWidthMajor
        val min = TypedValue().also { dialog.context.theme.resolveAttribute(attr, it, true) }
        val window = when (min.type) {
            TypedValue.TYPE_FRACTION -> min.getFraction(screen.widthPixels.toFloat(), screen.widthPixels.toFloat())
            TypedValue.TYPE_DIMENSION -> min.getDimension(screen)
            else -> return TILE_SP
        }
        val room = (window - box.paddingLeft - box.paddingRight + 2 * px(TILES_WIDER)) / texts.size - px(5f)   // 4 dp are the tile's padding
        val longest = Ui.textPaint(a, TILE_SP).run { texts.flatMap { it.split(' ') }.maxOf { measureText(it) } }
        return TILE_SP * minOf(1f, room / longest)
    }

    /** The wide filled button. It grows with its text, which may need two lines with a large font. */
    private fun main(b: Button) = box.addView(TextView(a).apply {
        text = b.text
        if (b.help != 0) Help.attach(this, b.text, a.getString(b.help))
        gravity = Gravity.CENTER
        textSize = 15f; typeface = Ui.medium; setTextColor(Ui.ON_ACCENT)
        minHeight = px(48f)
        setPadding(px(18f), px(8f), px(18f), px(8f))
        background = Ui.pill(a, Ui.primary)
        foreground = Ui.ripple(a, 100f)
        setOnClickListener { dialog.dismiss(); b.run() }
    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(6f); bottomMargin = px(6f) })

    private fun button(action: CardAction): Button = when (action) {
        // if the release has no APK for this phone, its page is opened
        CardAction.UPDATE -> Button(R.drawable.ic_install, a.getString(R.string.upd_install, updateTo), 0) {
            val rel = update!!
            if (rel.apkUrl != null) ApkInstaller.start(a, rel.apkUrl, app.pkg, app.label)
            else LinkStore.open(a, Link(rel.page), app.pkg, app.label)
        }
        CardAction.INSTALL_LINK -> links.first().first.let { l ->
            Button(R.drawable.ic_install, a.getString(R.string.install_link, LinkStore.name(a, l)), 0) { LinkStore.open(a, l, app.pkg, app.label) }
        }
        CardAction.INSTALL_BACKUP -> Button(R.drawable.ic_install, a.getString(R.string.bk_install), 0) {
            a.backupFor(app.pkg)?.let { ApkInstaller.fromBackup(a, app.pkg, app.label, it) }
        }
        CardAction.INSTALL_STORE -> Button(R.drawable.ic_store, a.getString(R.string.install_from, storeName()), R.string.h_install) { Store.open(a, app) }
        CardAction.OPEN -> Button(R.drawable.ic_open, a.getString(R.string.open_app), R.string.h_open) { Store.launch(a, app.pkg) }
        CardAction.FAVORITE -> Button(R.drawable.ic_heart_outline, a.getString(R.string.fv_title), R.string.h_favorite) {}   // see Heart.toggle
        CardAction.LEAVE_OUT -> Button(R.drawable.ic_leave_out, a.getString(R.string.exclude), R.string.h_exclude) { a.toggleExcluded(app.pkg) }
        CardAction.PUT_BACK -> Button(R.drawable.ic_put_back, a.getString(R.string.include), R.string.h_exclude) { a.toggleExcluded(app.pkg) }
        CardAction.INFO -> Button(R.drawable.ic_info, a.getString(R.string.app_settings), R.string.h_sys_settings) { Store.details(a, app.pkg) }
        CardAction.STORE -> Button(R.drawable.ic_store, a.getString(R.string.open_store), R.string.h_store) { Store.open(a, app) }
        CardAction.HISTORY -> Button(R.drawable.ic_history, a.getString(R.string.hi_title), R.string.h_card_history) { openHistory() }
        CardAction.COPY -> Button(R.drawable.ic_copy, a.getString(R.string.copy_pkg), R.string.h_copy) {
            a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(app.label, app.pkg))
            Toast.makeText(a, R.string.copied, Toast.LENGTH_SHORT).show()
        }
        CardAction.UNINSTALL -> Button(R.drawable.ic_delete, a.getString(R.string.uninstall), R.string.h_uninstall) { Uninstaller.one(a, app.pkg, app.label) }
        CardAction.FORGET -> Button(R.drawable.ic_leave_out, a.getString(R.string.gn_forget), R.string.h_forget) { UninstalledDialog.forget(a, listOf(app)) }
        CardAction.RECALL -> Button(R.drawable.ic_put_back, a.getString(R.string.gn_recall), R.string.h_recall) { UninstalledDialog.recall(a, app.pkg) }
    }

    /** Where «Install from …» leads. */
    private fun storeName() = when (app.source) {
        Source.APK, Source.APPSHELF, Source.KOMI, Source.PREINSTALLED, Source.UNKNOWN -> a.getString(R.string.store_any)
        Source.OTHER -> if (app.installer == Source.SOME_STORE) a.getString(R.string.store_any) else source
        else -> a.getString(app.source.title)
    }

    private companion object {
        /** The usual size of the texts of the buttons side by side, sp. */
        const val TILE_SP = 12.5f
        /** How far these buttons reach into the padding of the card on each side, dp. */
        const val TILES_WIDER = 14f
        /** The names in the details. */
        val NAMES = listOf(R.string.d_source, R.string.d_installer, R.string.d_version, R.string.d_installed, R.string.d_updated,
            R.string.d_uninstalled, R.string.d_archived, R.string.d_type, R.string.d_status, R.string.tg_title)
    }
}
