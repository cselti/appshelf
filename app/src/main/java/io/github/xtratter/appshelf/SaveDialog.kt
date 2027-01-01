package io.github.xtratter.appshelf

import io.github.xtratter.uikit.Expressive
import io.github.xtratter.uikit.Haptics
import io.github.xtratter.uikit.Help
import android.app.AlertDialog
import android.app.Dialog
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The pages «Save» and «Restore» of the menu ≡. Each is a whole screen in a window of its own over the main one, and stays open until
 * the user leaves it: what was done shows in its rows. Both begin with the app list and its main button; below are the other places and
 * things, each with what is known about it and what can be done ([SaveRows]).
 */
object SaveDialog {
    internal enum class Kind { SAVE, RESTORE }

    /** The page that is open. Only on the main thread. */
    private var page: Page? = null

    /**
     * Places that are being written to now, and how the last time ended, for the rows of «Save». Here and not in the page, because a run
     * goes on when the screen is rotated or the page is left. Only on the main thread.
     */
    internal val running = HashSet<SaveItem>()
    internal val results = HashMap<SaveItem, SaveResult>()

    /** «Save». */
    fun show(a: MainActivity) {
        if (a.installed == null) return
        results.clear()   // told when it was new; a page that only comes back after a rotation still shows it
        open(a, Kind.SAVE)
    }

    /** «Restore». */
    fun restore(a: MainActivity) {
        if (a.installed != null) open(a, Kind.RESTORE)   // all apps of an opened list would look missing
    }

    private fun open(a: MainActivity, kind: Kind) {
        page?.close()
        if (a.restore != null) return   // the pages are for the list of this phone
        page = Page(a, kind).also { it.show() }
    }

    /** What the colours of a page depend on. */
    internal fun look() = listOf(Ui.theme, Ui.light, Ui.translucent, Ui.base, Ui.primary)

    /** Something that a page tells about may have changed; restored settings may even have brought another theme. */
    fun refresh(a: MainActivity) {
        val p = page?.takeIf { it.a === a } ?: return
        if (p.look != look()) open(a, p.kind) else p.render()
    }

    internal fun closed(p: Page) {
        if (page !== p) return
        page = null
        if (p.kind == Kind.RESTORE) p.a.localBackupOnLaunch()   // it has waited, see [restoring]
    }

    /** Is the page «Restore» open? Then this phone may be about to get its apps back, and a save would replace the list that has them. */
    internal fun restoring(a: MainActivity) = page?.let { it.a === a && it.kind == Kind.RESTORE } == true

    // ---------- when the screen is recreated ----------

    fun saveState(a: MainActivity, out: Bundle) {
        page?.takeIf { it.a === a }?.let { out.putString("page", it.kind.name) }
    }

    /**
     * At once, not when the list of apps is there: a window that comes back after a file picker must be above the page. Until then the
     * page tells what it can.
     */
    fun restoreState(a: MainActivity, saved: Bundle) {
        Kind.entries.firstOrNull { it.name == saved.getString("page") }?.let { open(a, it) }
    }

    /** Close the page of this screen: the screen is going away, or it has to show something else. */
    fun detach(a: MainActivity) {
        val p = page?.takeIf { it.a === a } ?: return
        page = null
        p.close()
    }

    // ---------- what the buttons of «Save» do ----------

    /** When the place of [item] was last written to. */
    internal fun lastRun(p: Prefs, item: SaveItem) = if (item == SaveItem.WEBDAV) p.syncLast else p.localLast

    /** Send the list to the server or write the local backup at once. An open page «Save» says in the row how it went, else a message does. */
    internal fun now(a: MainActivity, item: SaveItem) {
        if (!running.add(item)) return
        results -= item
        page?.render()
        page?.say(a.getString(if (item == SaveItem.WEBDAV) R.string.dav_connecting else R.string.lb_saving))
        val app = a.applicationContext
        Thread {
            var older: Snapshot? = null
            val (text, ok) = if (item == SaveItem.WEBDAV) Sync.run(app).let { (if (it.ok) app.getString(R.string.sv_sent, it.message) else it.message.replaceFirstChar { c -> c.titlecase() }) to it.ok }
                else LocalBackup.run(app).also { older = it.older }.let { app.getString(if (it.ok) R.string.saved_to else R.string.save_failed, it.message) to it.ok }
            val at = lastRun(Prefs(app), item)
            a.runOnUiThread {
                running -= item
                Haptics.play(if (ok) Haptics.Kind.SUCCESS else Haptics.Kind.ERROR)
                val host = liveHost(a)
                val open = page?.takeIf { it.kind == Kind.SAVE }
                // without a screen it waits for the page that comes back with the next one
                if (open != null || host == null) results[item] = SaveResult(text, ok, at)
                else Toast.makeText(host, text, Toast.LENGTH_LONG).show()
                host?.refreshSummary()   // also draws the page again
                older?.let { host?.askOlder(it, null) }
                open?.say(text)
            }
        }.start()
    }

    // ---------- the windows of «Save» ----------

    /** «Share or export»: copies of the list to read or to pass on. */
    internal fun export(a: MainActivity) {
        val kit = DialogKit(a)
        val box = TagDialogs.box(kit, a.getString(R.string.sv_export), a.getString(R.string.sv_export_text)).apply { clipToPadding = false }
        val dialog = AlertDialog.Builder(a).setView(ScrollView(a).apply { addView(box) })
            .setNegativeButton(R.string.cancel, null).create()
        fun way(icon: Int, title: Int, sub: Int, act: () -> Unit) = box.addView(inWindow(kit, kit.row(kit.icon(icon, Ui.primary, 24f),
            a.getString(title), a.getString(sub)) { dialog.dismiss(); SaveChoice.orTell(a, act) }
            .apply { Help.attach(this, R.string.sv_export, R.string.h_sv_export) }, if (box.childCount == 2) 6f else 0f))
        way(R.drawable.ic_share, R.string.sv_x_share, R.string.sv_x_share_sub) { a.share() }
        way(R.drawable.ic_note, R.string.sv_x_md, R.string.sv_x_md_sub) { a.saveList(Format.MARKDOWN) }
        way(R.drawable.ic_file, R.string.sv_x_csv, R.string.sv_x_csv_sub) { a.saveList(Format.CSV) }
        dialog.show()
        Ui.glassDialog(dialog)
        Ui.opaqueWithoutBlur(dialog)
    }

    /** Place [row] in the box of a window, [top] dp under what is above it: its icon stands where the texts of the window begin. */
    internal fun <V : View> inWindow(kit: DialogKit, row: V, top: Float = 0f): V = row.apply {
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { marginStart = -kit.px(12f); marginEnd = -kit.px(6f); topMargin = kit.px(top) }
    }

    /**
     * Save only the selected [apps] or, if [tag] is set, the apps of this tag: their list to a file or, if a destination is set up, copies of their APK files.
     * With nothing to choose from, goes straight to the file.
     */
    fun saveSelected(a: MainActivity, apps: List<AppInfo> = a.selectedApps(), tag: String? = null) {
        if (apps.isEmpty()) return
        val pkgs = apps.mapTo(HashSet()) { it.pkg }
        val copies = if (ApkBackup.dest(Prefs(a)) == null) 0 else ApkBackup.pick(apps, a.packageName, ApkBackup.Scope.ALL).size
        if (copies == 0) return a.saveToFile(pkgs, tag)
        val items = listOf(
            a.getString(R.string.sv_m_file) to { a.saveToFile(pkgs, tag) },
            a.getString(R.string.sel_save_apk, copies) to { ApkBackupDialog.runNow(a, pkgs) },
        )
        AlertDialog.Builder(a).setTitle(a.selectionTitle(apps.size, tag))
            .setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }
            .setNegativeButton(R.string.cancel, null)
            .show().also { Ui.glassDialog(it) }
    }
}

/** One of the two pages, on the screen [a]. */
internal class Page(val a: MainActivity, val kind: SaveDialog.Kind) {
    /** The colours it was made in. */
    val look = SaveDialog.look()

    private val kit = DialogKit(a)
    private fun px(v: Float) = kit.px(v)
    private val dialog = Dialog(a, if (Ui.light) R.style.AppTheme_Light else R.style.AppTheme)
    private val body = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(px(12f), px(4f), px(12f), 0) }
    private val scroll = ScrollView(a).apply { clipToPadding = false; addView(body) }
    private val timeFmt = SimpleDateFormat("d MMM, HH:mm", Locale.getDefault())

    /** What the server or the folder of the local backup is being asked for, for the page «Restore»; null — nothing. The reply belongs to this screen, so it is not kept with [SaveDialog.running]. */
    private enum class Ask(val text: Int) {
        LISTS(R.string.dav_connecting), SETTINGS(R.string.dav_connecting), FOLDER_LISTS(R.string.fp_reading), FOLDER_SETTINGS(R.string.fp_reading)
    }
    private var asking: Ask? = null
    /** Counts the questions: the reply to an earlier one is not waited for any more. */
    private var asked = 0
    /** The name of the place of the local backup, from its storage provider, which may be slow (a cloud drive); null — not known yet. */
    private var localName: String? = null
    private var localNameOf = ""

    /** A row as it stands on the page. */
    private data class Shown(val row: SaveRow, val sub: String, val color: Int, val running: Boolean)
    /** All that the page says now: it is drawn again only if this changes, or a tap in progress would be lost each time. */
    private var drawn: Any? = null
    /** The button that had the focus of the keyboard and cannot have it while its action is running. */
    private var awaited: String? = null

    fun show() {
        val title = a.getString(if (kind == SaveDialog.Kind.SAVE) R.string.sv_save else R.string.sv_restore)
        val bar = LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(6f), px(6f), px(16f), px(6f))
            addView(kit.icon(R.drawable.ic_back, Ui.TEXT, 48f).apply {
                setPadding(px(12f), px(12f), px(12f), px(12f))
                background = Ui.ripple(a, 100f)
                contentDescription = a.getString(R.string.close)
                setOnClickListener { close() }
                Haptics.onClick(this)
            })
            addView(TextView(a).apply {
                text = title; textSize = 22f; typeface = Ui.medium; setTextColor(Ui.TEXT)
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                setPadding(px(6f), 0, 0, 0)
                if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        // not wider than a text is good to read, on a tablet or in landscape
        val column = object : LinearLayout(a) {
            override fun onMeasure(widthSpec: Int, heightSpec: Int) {
                val most = px(560f)
                super.onMeasure(if (MeasureSpec.getSize(widthSpec) > most) MeasureSpec.makeMeasureSpec(most, MeasureSpec.EXACTLY) else widthSpec, heightSpec)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            addView(bar)
            addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        val root = FrameLayout(a).apply { addView(column, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER_HORIZONTAL)) }
        // clear of the system bars and the camera cutout; the rows scroll on under the bar at the bottom
        @Suppress("DEPRECATION")
        root.setOnApplyWindowInsetsListener { _, ins ->
            val bottom: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                root.setPadding(bars.left, bars.top, bars.right, 0); bottom = bars.bottom
            } else {
                root.setPadding(ins.systemWindowInsetLeft, ins.systemWindowInsetTop, ins.systemWindowInsetRight, 0); bottom = ins.systemWindowInsetBottom
            }
            scroll.setPadding(0, 0, 0, bottom + px(20f))
            ins
        }
        dialog.setContentView(root)
        dialog.setTitle(title)
        dialog.window?.let {
            Ui.screen(it)
            it.setLayout(-1, -1)
            it.setWindowAnimations(android.R.style.Animation_Dialog)
        }
        dialog.setOnDismissListener { SaveDialog.closed(this) }
        // a window above the page or a file picker may have changed something without telling
        root.viewTreeObserver.addOnWindowFocusChangeListener { if (it) render() }
        fill()
        dialog.show()
    }

    fun close() {
        runCatching { dialog.dismiss() }
    }

    /** Draw again what the page tells. It closes when a saved list has been opened: the main screen is about that list then. */
    fun render() {
        if (!dialog.isShowing) return
        if (a.restore != null) return close()
        fill()
    }

    /** TalkBack says [text]; the page only shows it, and in a row that is made anew. Posted after the focus that [fill] gives back. */
    fun say(text: String) {
        body.post { if (dialog.isShowing) body.announceForAccessibility(text) }
    }

    /** Draw the page if it has something else to say than what is there; what had the focus has it again afterwards. */
    private fun fill() {
        val p = a.prefs
        val loaded = a.installed != null
        val rows = (if (kind == SaveDialog.Kind.SAVE) SaveRows.save(state()) else SaveRows.restore(p.davUrl.isNotEmpty(), Places.folder(a) != null)).map(::shown)
        val scope = if (kind == SaveDialog.Kind.SAVE) SaveChoice.scope(a) else null
        val now = listOf(loaded, rows, scope, asking, p.lastSaved, p.lastSavedName)
        if (now == drawn) return
        drawn = now
        var focus = body.findFocus()?.tag as? String
        if (focus != null && focus == awaited?.substringBefore(':')) focus = awaited
        awaited = null
        val spoken = tagged(body).firstOrNull { it.isAccessibilityFocused }?.tag as? String
        body.removeAllViews()
        if (scope != null) save(scope, rows, loaded) else restore(rows, loaded)
        if (focus != null && body.findViewWithTag<View>(focus)?.requestFocus() != true) {
            awaited = focus
            body.findViewWithTag<View>(focus.substringBefore(':'))?.requestFocus()
        }
        if (spoken != null) body.post { body.findViewWithTag<View>(spoken)?.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null) }
    }

    /** All views in [v] that can be found again by their tag after the page was drawn anew: what can be tapped. */
    private fun tagged(v: View): List<View> =
        (if (v.tag is String) listOf(v) else emptyList()) + if (v is ViewGroup) (0 until v.childCount).flatMap { tagged(v.getChildAt(it)) } else emptyList()

    // ---------- the parts ----------

    private fun text(s: String, size: Float, color: Int, face: Typeface = Ui.regular) = TextView(a).apply {
        text = s; textSize = size; setTextColor(color); typeface = face; setLineSpacing(0f, 1.1f)
    }

    private fun top(dp: Float, height: Int = -2) = LinearLayout.LayoutParams(-1, height).apply { topMargin = px(dp) }

    /** The main card, for the app list, in the colours of the summary of the main screen. */
    private fun hero(help: Int, fill: LinearLayout.() -> Unit) = body.addView(LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        background = Expressive.pill(a, Ui.heroCard, 32f)
        setPadding(px(20f), px(18f), px(20f), px(20f))
        addView(text(a.getString(R.string.sv_list), 13f, Ui.primary, Ui.medium))
        fill()
        Help.attach(this, R.string.sv_list, help)
    })

    /**
     * A button of the main card over its whole width: the [icon] and its text, together in the middle. [filled] is the one that the page
     * is for. A text too long for one line is made smaller, down to 12 sp; with a large font it then takes two lines, and the button grows.
     */
    private fun LinearLayout.wide(icon: Int, label: Int, filled: Boolean, help: Int, topDp: Float, enabled: Boolean = true, id: String = "second", onClick: () -> Unit) {
        val color = if (filled) Ui.ON_ACCENT else Ui.onHero
        val name = text(a.getString(label), 15f, color, Ui.medium).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        val full = Ui.sp(a, 15f)
        val wanted = TextPaint(name.paint).apply { textSize = full }.measureText(name.text.toString())
        addView(object : LinearLayout(a) {
            override fun onMeasure(widthSpec: Int, heightSpec: Int) {
                kit.resize(name, full, wanted, MeasureSpec.getSize(widthSpec) - paddingLeft - paddingRight - px(20f + 8f), 12f)
                super.onMeasure(widthSpec, heightSpec)
            }
        }.apply {
            gravity = Gravity.CENTER
            minimumHeight = a.dp(Ui.buttonDp)
            setPadding(px(14f), px(6f), px(14f), px(6f))
            // the same shapes as the buttons of the main screen
            background = if (filled) Ui.pill(a, Ui.primary) else Ui.pill(a, Ui.withAlpha(Ui.primary, 0.12f), Ui.withAlpha(Ui.primary, 0.35f))
            foreground = Ui.ripple(a, 100f)
            isEnabled = enabled; alpha = if (enabled) 1f else 0.6f
            tag = if (filled) "main" else id   // for the focus, see fill
            addView(kit.icon(icon, color, 20f))
            // not centred in itself: in two lines it is as wide as the room, and its text must begin at the icon
            addView(name, LinearLayout.LayoutParams(-2, -2).apply { marginStart = px(8f) })
            setOnClickListener { onClick() }
            Haptics.onClick(this)
            Help.attach(this, label, help)
        }, top(topDp))
    }

    /** A card with a [title] above it and a row for each of [rows]. */
    private fun card(title: Int, rows: List<Shown>) {
        body.addView(text(a.getString(title), 14f, Ui.primary, Ui.medium).apply { setPadding(px(10f), px(20f), px(10f), px(8f)) })
        body.addView(LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            background = GlassDrawable(a, 24f)
            setPadding(px(4f), px(4f), px(4f), px(4f))
            for (r in rows) {
                // a thin line from where the texts begin
                if (childCount > 0) addView(View(a).apply { setBackgroundColor(Ui.ink(0x1A)) },
                    LinearLayout.LayoutParams(-1, px(1f).coerceAtLeast(1)).apply { marginStart = px(50f); marginEnd = px(12f) })
                addView(row(r))
            }
        })
    }

    /** What the row [r] says now: that it is being done, how that ended, or its state. */
    private fun shown(r: SaveRow): Shown {
        if (r.item in SaveDialog.running) return Shown(r, a.getString(if (r.item == SaveItem.LOCAL) R.string.lb_saving else R.string.dav_connecting), Ui.TEXT2, true)
        asking?.takeIf { r.item == SaveItem.SETTINGS_SERVER && it == Ask.SETTINGS || r.item == SaveItem.SETTINGS_FOLDER && it == Ask.FOLDER_SETTINGS }
            ?.let { return Shown(r, a.getString(it.text), Ui.TEXT2, true) }
        val result = SaveRows.current(SaveDialog.results[r.item], r, SaveDialog.lastRun(a.prefs, r.item))
        if (result == null) {
            SaveDialog.results -= r.item
            return Shown(r, line(r), if (r.warn) Ui.WARN else Ui.TEXT2, false)
        }
        SaveDialog.results[r.item] = result
        return Shown(r, result.text, if (result.ok) Ui.OK else Ui.WARN, false)
    }

    private fun row(s: Shown): View {
        val r = s.row
        val (icon, title, help) = when (r.item) {
            SaveItem.WEBDAV -> Triple(R.drawable.ic_cloud, R.string.dav_title, R.string.h_dav)
            SaveItem.LOCAL -> Triple(R.drawable.ic_folder, R.string.lb_title, R.string.h_local_backup)
            SaveItem.APK -> Triple(R.drawable.ic_backup, R.string.bk_title, R.string.h_apk)
            SaveItem.SETTINGS -> Triple(R.drawable.ic_settings, R.string.sec_settings, R.string.h_sv_settings)
            SaveItem.LINKS -> Triple(R.drawable.ic_link, R.string.links_export, R.string.h_sv_links)
            SaveItem.SETTINGS_FILE -> Triple(R.drawable.ic_file, R.string.open_from_file, R.string.h_rs_settings)
            SaveItem.SETTINGS_FOLDER -> Triple(R.drawable.ic_folder, R.string.open_from_folder, R.string.h_rs_settings)
            SaveItem.SETTINGS_SERVER -> Triple(R.drawable.ic_cloud, R.string.open_from_server, R.string.h_rs_settings)
        }
        val button = when (r.button) {
            SaveButton.SET_UP -> R.string.sv_setup
            SaveButton.OPEN -> null
            SaveButton.NOW -> when (r.item) {
                SaveItem.WEBDAV -> R.string.dav_send_now
                SaveItem.LOCAL -> R.string.lb_save_now
                else -> R.string.bk_now
            }
        }
        return kit.row(kit.icon(icon, Ui.primary, 24f), a.getString(title), s.sub, s.color, button?.let { a.getString(it) },
            onButton = if (r.button == SaveButton.NOW) { { now(r.item) } } else null, chevron = r.button == SaveButton.OPEN, enabled = !s.running) { open(r.item) }.apply {
            Help.attach(this, title, help)
            // for the focus, see fill: the button, the last one in the row, is a stop of its own only if it does something else
            tag = r.item.name
            if (r.button == SaveButton.NOW) getChildAt(childCount - 1).tag = r.item.name + ":now"
        }
    }

    /** What a row says while nothing is running in it. */
    private fun line(r: SaveRow): String = when (val l = r.line) {
        SaveLine.Off -> a.getString(when (r.item) {
            SaveItem.WEBDAV -> R.string.dav_sub_off
            SaveItem.LOCAL -> R.string.lb_sub_off
            else -> R.string.bk_sub_off
        })
        is SaveLine.Status -> l.text
        SaveLine.Manual -> if (r.item == SaveItem.WEBDAV) a.getString(R.string.dav_sub_manual) else a.getString(R.string.lb_sub_manual, localName())
        SaveLine.OnLaunch -> a.getString(R.string.lb_sub_launch, localName())
        is SaveLine.Copies -> {
            val made = l.count.toString() + " " + a.resources.getQuantityString(R.plurals.apps, l.count) + " · " + time(l.at)
            when (l.here) {
                true -> apkPlace() + " · " + made
                false -> a.getString(R.string.sv_apk_elsewhere, apkPlace(), made)
                null -> made   // where is not known, so it is not said
            }
        }
        SaveLine.NoCopies -> a.getString(R.string.sv_apk_never) + " · " + apkPlace()
        is SaveLine.Saved -> a.getString(R.string.sv_saved, time(l.at))
        SaveLine.Never -> a.getString(R.string.sv_not_yet)
        is SaveLine.Links -> a.resources.getQuantityString(R.plurals.links_export_sub, l.count, l.count)
        SaveLine.Choose -> a.getString(if (r.item == SaveItem.SETTINGS_FILE) R.string.rs_settings_file_sub else R.string.rs_settings_server_sub)
        SaveLine.NeedsServer -> a.getString(R.string.open_server_off)
    }

    private fun time(ms: Long) = timeFmt.format(Date(ms))

    private fun apkPlace() = a.getString(if (ApkBackup.dest(a.prefs) == ApkBackup.Dest.WEBDAV) R.string.bk_sub_webdav else R.string.bk_sub_folder)

    /** Asked for once for each place; the row is drawn again when the name is there. */
    private fun localName(): String {
        val p = a.prefs
        val place = LocalBackup.dest(p)?.uri.orEmpty()
        if (place != localNameOf) {
            localNameOf = place
            localName = null
            if (place.isNotEmpty()) Thread {
                val name = LocalBackup.targetDisplayName(a, p)
                a.ui { if (localNameOf == place) { localName = name; render() } }
            }.start()
        }
        return localName ?: "…"
    }

    /** The line of a schedule without the name of its place, which is the title of the row. */
    private fun status(line: Pair<String, Boolean>?, place: String) =
        line?.let { it.first.removePrefix(place).replaceFirstChar { c -> c.titlecase() } to it.second }

    // ---------- «Save» ----------

    private fun state() = a.prefs.let { p -> SaveState(
        server = p.davUrl.isNotEmpty(), sync = status(a.syncLine(), "WebDAV: "),
        localTarget = LocalBackup.target(p) != null, local = status(a.localBackupLine(), a.getString(R.string.lb_line_prefix)), localOnLaunch = p.localOnLaunch,
        apkDest = ApkBackup.dest(p) != null, apkAt = p.apkLast, apkCount = p.apkLastCount, apkHere = if (p.apkLastPlace.isEmpty()) null else p.apkLastPlace == ApkBackup.place(p),
        settingsAt = p.settingsSaved, links = LinkStore.mine(a).count { it.value.links.isNotEmpty() },
    ) }

    private fun save(scope: Pair<String, Boolean>, rows: List<Shown>, loaded: Boolean) {
        val p = a.prefs
        hero(R.string.h_sv_list) {
            if (p.lastSaved > 0) {
                addView(text(a.getString(R.string.sv_saved, time(p.lastSaved)), 18f, Ui.onHero, Ui.medium), top(6f))
                if (p.lastSavedName.isNotEmpty()) addView(text(p.lastSavedName, 13.5f, Ui.onHero2).apply { maxLines = 3; ellipsize = TextUtils.TruncateAt.END }, top(2f))
            } else addView(text(a.getString(R.string.sv_never), 13.5f, Ui.hintText).apply {
                background = GlassDrawable(a, 16f, Ui.hintFill)
                setPadding(px(14f), px(10f), px(14f), px(10f))
            }, top(10f))
            addView(kit.action(scope.first, if (scope.second) Ui.heroWarn else Ui.onHero, R.string.change, R.string.sc_choose, R.string.h_sv_scope) { SaveChoice.choose(a) }
                .apply { getChildAt(1).tag = "change" }, top(12f))
            wide(R.drawable.ic_save, R.string.save_file, true, R.string.h_sv_file, 6f, loaded) { SaveChoice.orTell(a) { a.saveList(Format.JSON) } }
            wide(R.drawable.ic_share, R.string.sv_export, false, R.string.h_sv_export, 10f, loaded) { SaveDialog.export(a) }
        }
        card(R.string.sv_sec_auto, rows.filter { it.row.item in SaveRows.AUTOMATIC })
        card(R.string.sv_sec_more, rows.filter { it.row.item !in SaveRows.AUTOMATIC })
    }

    /** The row itself: the settings of its place, or the way on. */
    private fun open(item: SaveItem) {
        SaveDialog.results -= item   // the settings of the place may change what it was about, even if the row stays the same
        when (item) {
            SaveItem.WEBDAV -> SyncDialog.show(a)
            SaveItem.LOCAL -> LocalBackupDialog.show(a)
            SaveItem.APK -> ApkBackupDialog.show(a)
            SaveItem.SETTINGS -> SettingsDialog.save(a)
            SaveItem.LINKS -> a.exportLinks()
            SaveItem.SETTINGS_FILE -> a.openSettingsFile()
            SaveItem.SETTINGS_FOLDER -> Places.folder(a)?.let { place -> ask(Ask.FOLDER_SETTINGS) { SettingsDialog.from(a, place, it) } }
            SaveItem.SETTINGS_SERVER -> when (val place = Places.server(a)) {
                null -> SyncDialog.show(a)
                else -> ask(Ask.SETTINGS) { SettingsDialog.from(a, place, it) }
            }
        }
    }

    /**
     * Ask the server or the folder with [send], which gets what to call when the reply is there. That says whether the reply is still wanted: not if the
     * page has been left, a list has been opened from a file, or something else has been asked for since.
     */
    private fun ask(what: Ask, send: (() -> Boolean) -> Unit) {
        if (asking == what) return
        asking = what
        val mine = ++asked
        render()
        say(a.getString(what.text))
        send {
            if (asked == mine) asking = null
            render()
            asked == mine && dialog.isShowing
        }
    }

    /** The button of a row: do it at once. APK copies have a window of their own, with their progress. */
    private fun now(item: SaveItem) = if (item == SaveItem.APK) ApkBackupDialog.runNow(a) else SaveDialog.now(a, item)

    // ---------- «Restore» ----------

    private fun restore(rows: List<Shown>, loaded: Boolean) {
        hero(R.string.h_rs_file) {
            addView(text(a.getString(R.string.rs_text), 14.5f, Ui.onHero), top(8f))
            wide(R.drawable.ic_restore, R.string.rs_open_file, true, R.string.h_rs_file, 16f, loaded) { a.openList() }
            if (Places.folder(a) != null) {
                val reading = asking == Ask.FOLDER_LISTS
                wide(R.drawable.ic_folder, if (reading) R.string.fp_reading else R.string.rs_open_folder, false, R.string.h_rs_folder, 10f, loaded && !reading, "folder") {
                    // asked for now: the user may have chosen another folder since the page was drawn
                    Places.folder(a)?.let { place -> ask(Ask.FOLDER_LISTS) { ServerLists.open(a, place, it) } }
                }
            }
            // the way to a list from the old phone, so it is there on a new one too, before the server is set up
            val server = Places.server(a)
            when {
                server == null -> wide(R.drawable.ic_cloud, R.string.rs_setup_server, false, R.string.h_rs_server, 10f) { SyncDialog.show(a) }
                asking == Ask.LISTS -> wide(R.drawable.ic_cloud, R.string.dav_connecting, false, R.string.h_rs_server, 10f, enabled = false) {}
                else -> wide(R.drawable.ic_cloud, R.string.rs_open_server, false, R.string.h_rs_server, 10f, loaded) { ask(Ask.LISTS) { ServerLists.open(a, server, it) } }
            }
        }
        card(R.string.sec_settings, rows)
        body.addView(text(a.getString(R.string.rs_settings_text), 12.5f, Ui.TEXT3).apply { setPadding(px(10f), px(10f), px(10f), 0) })
    }
}
