package io.github.xtratter.appshelf

import android.app.AlertDialog
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import io.github.xtratter.appshelf.History.Kind
import io.github.xtratter.uikit.Haptics
import io.github.xtratter.uikit.Help
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** The window «History»: installs, updates and uninstalls by day, and the comparison with another phone. */
object HistoryDialog {
    internal enum class Period(val title: Int, val days: Int) {
        WEEK(R.string.hi_week, 7), MONTH(R.string.hi_month, 30), QUARTER(R.string.hi_quarter, 90), ALL(R.string.hi_all, 0)
    }

    /**
     * What the window shows; it is there again after the screen was recreated. [pkg] — all entries of this app with the name [label],
     * without search and filters; else those of all apps.
     */
    internal class State(val pkg: String? = null, val label: String = "", var period: Period = Period.MONTH, var kind: Kind? = null, var query: String = "")

    private val open = ArrayList<HistoryWindow>()
    /** The windows of a screen that was recreated: they wait for its list of apps. */
    private var waiting: Pair<MainActivity, List<State>>? = null

    fun show(a: MainActivity) = show(a, State())

    /** The history of one app. */
    fun show(a: MainActivity, pkg: String, label: String) = show(a, State(pkg, label))

    private fun show(a: MainActivity, state: State) {
        val w = HistoryWindow(a, state)
        open += w
        w.show { open -= w }
    }

    // ---------- when the screen is recreated ----------

    fun save(a: MainActivity, out: Bundle) {
        // it may be recreated once more before its list is there
        val windows = waiting?.takeIf { it.first === a }?.second.orEmpty() + open.filter { it.a === a }.map { it.state }
        if (windows.isNotEmpty()) out.putParcelableArrayList("history", windows.mapTo(ArrayList()) { s ->
            Bundle().apply {
                putString("pkg", s.pkg); putString("label", s.label)
                putString("period", s.period.name); putString("kind", s.kind?.name); putString("query", s.query)
            }
        })
    }

    fun restore(a: MainActivity, saved: Bundle) {
        @Suppress("DEPRECATION")   // the new one needs Android 13
        val windows = saved.getParcelableArrayList<Bundle>("history").orEmpty().map { b ->
            State(b.getString("pkg"), b.getString("label").orEmpty(), Period.entries.firstOrNull { it.name == b.getString("period") } ?: Period.MONTH,
                Kind.entries.firstOrNull { it.name == b.getString("kind") }, b.getString("query").orEmpty())
        }
        if (windows.isEmpty()) return
        waiting = a to windows
        a.whenLoaded { waiting = null; for (s in windows) show(a, s) }
    }

    fun detach(a: MainActivity) {
        if (waiting?.first === a) waiting = null
        for (w in open.toList()) if (w.a === a) w.dismiss()
    }

    // ---------- the server ----------

    /** Add what the lists of this phone on the server tell; [button] says how it goes. */
    internal fun load(a: MainActivity, button: TextView) {
        button.setText(R.string.dav_connecting)
        button.isEnabled = false
        Thread {
            val mark = HistoryStore.mark()
            val r = runCatching { loadVersions(a).let { it.size to HistoryStore.add(a, it, mark) } }
            a.ui {
                button.isEnabled = true
                r.onSuccess { (lists, new) -> button.text = a.getString(R.string.hi_loaded, lists, new) }
                    .onFailure { e -> button.text = Sync.error(a, e as? Exception ?: Exception(e)) }
            }
        }.start()
    }

    /** A list of all apps of a phone: not its settings and not a selection the user put there. */
    private fun isFullList(e: WebDav.Entry) =
        !e.dir && e.name.endsWith(".json", true) && e.name != SettingsIO.DAV_FILE && !ListFile.isSelection(e.name)

    /** Версии списка этого телефона с сервера (последние 40). Только в фоне. */
    private fun loadVersions(a: MainActivity): List<Snapshot> {
        val p = Prefs(a)
        val dav = Sync.dav(p)
        val folder = Sync.deviceFolder(a, p)
        val names = dav.list(folder).filter(::isFullList).map { it.name }.sorted().takeLast(40)
        return names.mapNotNull { n -> runCatching { ListFile.read(dav.get("$folder/$n").toString(Charsets.UTF_8)) }.getOrNull() }
    }

    /** Выбрать другой телефон на сервере и сравнить его последний список с этим телефоном. */
    internal fun pickPhone(a: MainActivity) {
        val p = Prefs(a)
        Toast.makeText(a, R.string.dav_connecting, Toast.LENGTH_SHORT).show()
        Thread {
            val r = runCatching {
                val dav = Sync.dav(p)
                val mine = Sync.deviceFolder(a, p)
                dav.list().filter { it.dir && it.name != mine && it.name != "apk" }.mapNotNull { d ->
                    val newest = dav.list(d.name).filter(::isFullList).maxByOrNull { it.modified }
                    newest?.let { d.name to it.name }
                }
            }
            a.ui {
                val phones = r.getOrElse { e -> Toast.makeText(a, Sync.error(a, e as? Exception ?: Exception(e)), Toast.LENGTH_LONG).show(); return@ui }
                if (phones.isEmpty()) { Toast.makeText(a, R.string.hi_no_phones, Toast.LENGTH_LONG).show(); return@ui }
                AlertDialog.Builder(a).setTitle(R.string.hi_compare)
                    .setItems(phones.map { it.first }.toTypedArray()) { _, i -> compare(a, phones[i].first, phones[i].second) }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show().also { Ui.glassDialog(it) }
            }
        }.start()
    }

    private fun compare(a: MainActivity, phone: String, file: String) = PhoneCompare.fromServer(a, phone, "$phone/$file")
}

private class HistoryWindow(val a: MainActivity, val state: HistoryDialog.State) {
    /** Said in the list instead of entries. */
    private class Note(val text: String)

    private val kit = DialogKit(a)
    private fun px(v: Float) = kit.px(v)
    private val dayFmt = SimpleDateFormat("d MMMM yyyy, EEEE", Locale.getDefault())
    private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

    /** The entries of the chosen period, the newest first; null — they are still being read. */
    private var events: List<History.Event>? = null
    /** They could not be read. */
    private var failed = false
    private var backupsAsked = false
    /** The card of an app that is not on the phone, and how to open it again. */
    private var goneCard: Pair<AlertDialog, () -> Unit>? = null
    private var dialog: AlertDialog? = null
    private val changed: () -> Unit = { load() }

    private val periods = LinearLayout(a)
    private val kinds = LinearLayout(a)
    private val adapter = Adapter()

    fun show(closed: () -> Unit) {
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(20f), px(16f), px(20f), 0)
            // as high as the window can be: the list gets what is left, however few entries it has. One app has only some
            if (state.pkg == null) minimumHeight = a.resources.displayMetrics.heightPixels
        }
        box.addView(LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(a).apply {
                    text = if (state.pkg == null) a.getString(R.string.hi_title) else state.label
                    textSize = 20f; typeface = Ui.medium; setTextColor(Ui.TEXT); maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                })
                if (state.pkg != null) addView(kit.label(a.getString(R.string.hi_title)))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(kit.icon(R.drawable.ic_delete, Ui.TEXT2, 44f).apply {
                setPadding(px(11f), px(11f), px(11f), px(11f))
                background = Ui.ripple(a, 100f)
                contentDescription = a.getString(R.string.hi_delete)
                setOnClickListener { delete(state.pkg, state.label) }
                Help.attach(this, R.string.hi_delete, if (state.pkg == null) R.string.h_hi_delete else R.string.hi_delete_app_text)
            })
        })
        val list = ListView(a)
        // the newest entries found, wherever the list was scrolled to
        if (state.pkg == null) box.addView(kit.search(R.string.hi_search, state.query) { state.query = it; fill(); list.setSelection(0) },
            kit.gap(6f).apply { bottomMargin = px(4f) })
        // the filters scroll away with the list, so that it has room in a low window
        val head = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        for (row in listOf(periods, kinds)) head.addView(HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(row) }, kit.gap(8f))
        box.addView(list.apply {
            divider = null
            if (state.pkg == null) addHeaderView(head, null, false)
            adapter = this@HistoryWindow.adapter
            setOnItemClickListener { parent, _, i, _ -> (parent.getItemAtPosition(i) as? History.Event)?.let { Haptics.play(Haptics.Kind.TAP); card(it) } }
            setOnItemLongClickListener { parent, _, i, _ -> (parent.getItemAtPosition(i) as? History.Event)?.let { delete(it.pkg, it.label) } != null }
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        val dav = state.pkg == null && Prefs(a).davUrl.isNotEmpty()
        if (dav) box.addView(TextView(a).apply {
            setText(R.string.hi_from_server); textSize = 14f; setTextColor(Ui.primary); setPadding(px(4f), px(10f), 0, px(6f))
            setOnClickListener { HistoryDialog.load(a, this) }
        })

        val b = AlertDialog.Builder(a).setView(box).setNegativeButton(R.string.close, null)
        if (dav) b.setNeutralButton(R.string.hi_compare) { _, _ -> HistoryDialog.pickPhone(a) }
        val d = b.create()
        dialog = d
        HistoryStore.watch(changed)
        d.setOnDismissListener { HistoryStore.unwatch(changed); dialog = null; closed() }
        fill()
        load()
        d.show()
        Ui.glassDialog(d)
        Ui.opaqueWithoutBlur(d)
    }

    fun dismiss() { dialog?.dismiss() }

    // ---------- the entries ----------

    private fun from(p: HistoryDialog.Period) = if (p.days == 0) 0L else System.currentTimeMillis() - p.days * 24L * 60 * 60 * 1000

    private fun load() {
        val period = state.period
        Thread {
            val found = runCatching { if (state.pkg != null) HistoryStore.of(a, state.pkg) else HistoryStore.events(a, from(period)) }
                .onFailure { Log.w("AppShelf", "history: not read", it) }
            a.ui {
                if (dialog == null || period != state.period) return@ui
                failed = found.isFailure
                events = found.getOrDefault(emptyList())
                askBackups()
                fill()
            }
        }.start()
    }

    /** Which of the apps that are not on the phone have a copy to install: their cards offer it. */
    private fun askBackups() {
        val here = a.installed?.mapTo(HashSet()) { it.pkg } ?: return
        if (state.pkg != null || backupsAsked || events.orEmpty().all { it.pkg in here }) return
        backupsAsked = true
        a.refreshBackups { ok ->
            if (!ok) backupsAsked = false   // the next time the entries are read
            // a card opened meanwhile does not know the copies yet
            goneCard?.let { (card, again) -> if (ok && dialog != null && card.isShowing) { card.dismiss(); again() } }
        }
    }

    /** Show the entries that fit the search and the chosen kind, with a heading for each day. */
    private fun fill() {
        val all = events ?: return chips(emptyList())
        val q = state.query.lowercase()
        val found = all.filter { q.isEmpty() || History.matches(it, q) }
        chips(found)
        val rows = ArrayList<Any>()
        val c = Calendar.getInstance()
        var dayStart = Long.MAX_VALUE
        for (e in found) if (state.kind == null || e.kind == state.kind) {
            if (e.time < dayStart) {
                c.timeInMillis = e.time
                for (f in intArrayOf(Calendar.HOUR_OF_DAY, Calendar.MINUTE, Calendar.SECOND, Calendar.MILLISECOND)) c.set(f, 0)
                dayStart = c.timeInMillis
                rows += dayFmt.format(Date(e.time)).replaceFirstChar { it.titlecase() }
            }
            rows += e
        }
        if (rows.isEmpty()) rows += Note(a.getString(when {
            failed -> R.string.hi_e_read
            state.pkg != null -> R.string.hi_none
            q.isEmpty() && state.kind == null -> R.string.hi_nothing
            else -> R.string.hi_not_found
        }))
        adapter.show(rows)
    }

    private fun chips(found: List<History.Event>) {
        periods.removeAllViews()
        for (p in HistoryDialog.Period.entries) a.addChip(periods, a.getString(p.title), p == state.period, null, R.string.h_hi_period) {
            if (p != state.period) { state.period = p; load(); fill() }
        }
        kinds.removeAllViews()
        val counts = found.groupingBy { it.kind }.eachCount()
        fun chip(title: Int, n: Int, kind: Kind?) = a.addChip(kinds, a.getString(title) + " · " + n, kind == state.kind, null, R.string.h_hi_kind) { state.kind = kind; fill() }
        chip(R.string.all, found.size, null)
        for (k in Kind.entries) chip(title(k), counts[k] ?: 0, k)
    }

    private fun title(k: Kind) = when (k) {
        Kind.INSTALLED -> R.string.hi_installed
        Kind.UPDATED -> R.string.hi_updated
        Kind.UNINSTALLED -> R.string.hi_removed
    }

    private fun color(k: Kind) = when (k) {
        Kind.INSTALLED -> Ui.OK
        Kind.UPDATED -> Ui.primary
        Kind.UNINSTALLED -> Ui.HOT
    }

    // ---------- what can be done ----------

    /** The card of the app: of this phone, or with what the history knows about one that is not there, which can be installed again. */
    private fun card(e: History.Event) {
        val list = a.installed ?: return   // still loading
        // the list on the screen may be behind the phone, in both directions
        val here = Apps.isInstalled(a, e.pkg)
        list.firstOrNull { here && it.pkg == e.pkg }?.let { return card(it) }
        Thread {
            val app = if (here) runCatching { Apps.load(a, reuse = true) }.getOrDefault(emptyList()).firstOrNull { it.pkg == e.pkg } else null
            val past = runCatching { HistoryStore.of(a, e.pkg) }.getOrDefault(emptyList()).ifEmpty { listOf(e) }
            a.ui { if (dialog != null) { if (app != null) card(app) else if (!here) gone(past) } }
        }.start()
    }

    private fun card(app: AppInfo) {
        DetailsDialog.show(a, Row(app, a.sourceText(app), a.dateText(app.firstInstall), installed = if (a.restore != null) true else null), a.sourceText(app))
    }

    /** The card of an app that is not on the phone, from its entries [past]. If the newest one is not its uninstall, the card says nothing about when that was. */
    private fun gone(past: List<History.Event>) {
        val app = History.lastKnown(past)
        val e = past.first().takeIf { it.kind == Kind.UNINSTALLED }
        val date = e?.let { a.dateText(it.time) }.orEmpty()
        val text = if (e?.noticed == true) a.getString(R.string.hi_noticed_on, date) else date
        goneCard = DetailsDialog.show(a, Row(app, a.sourceText(app), a.dateText(app.firstInstall), installed = false, uninstalled = text), a.sourceText(app)) to { gone(past) }
    }

    /** Ask, then delete the entries of the app [pkg] with the name [label], or all. */
    private fun delete(pkg: String?, label: String) {
        AlertDialog.Builder(a)
            .setTitle(if (pkg == null) a.getString(R.string.hi_delete_all) else a.getString(R.string.hi_delete_app, label))
            .setMessage(if (pkg == null) R.string.hi_delete_all_text else R.string.hi_delete_app_text)
            .setPositiveButton(R.string.lk_delete) { _, _ ->
                Thread {
                    if (!HistoryStore.delete(a, pkg)) a.ui { Haptics.play(Haptics.Kind.ERROR); Toast.makeText(a, R.string.hi_e_delete, Toast.LENGTH_LONG).show() }
                }.start()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show().also { Ui.glassDialog(it) }
    }

    // ---------- the list ----------

    private inner class Adapter : BaseAdapter() {
        private var rows: List<Any> = emptyList()

        fun show(new: List<Any>) { rows = new; notifyDataSetChanged() }

        override fun getCount() = rows.size
        override fun getItem(i: Int) = rows[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getViewTypeCount() = 3
        override fun getItemViewType(i: Int) = when (rows[i]) { is History.Event -> 0; is Note -> 1; else -> 2 }
        override fun isEnabled(i: Int) = state.pkg == null && rows[i] is History.Event   // the window of one app was opened from its card

        override fun getView(i: Int, old: View?, parent: ViewGroup): View = when (val r = rows[i]) {
            is History.Event -> (old as? EventView ?: EventView()).also { it.show(r) }
            is Note -> (old as? TextView ?: kit.label("", 14.5f).apply { setPadding(px(4f), px(20f), px(4f), px(8f)) }).also { it.text = r.text }
            else -> (old as? TextView ?: TextView(a).apply {
                textSize = 13.5f; typeface = Ui.medium; setTextColor(Ui.primary); setPadding(px(4f), px(14f), 0, px(4f))
            }).also { it.text = r as String }
        }
    }

    /** One entry: the icon; the name and the time; what happened, the versions and the source. For one app, what happened is in place of the name. */
    private inner class EventView : LinearLayout(a) {
        private val icon = ImageView(a)
        private val name = TextView(a).apply { textSize = 15f; setTextColor(Ui.TEXT); maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        private val time = TextView(a).apply { textSize = 12.5f; setTextColor(Ui.TEXT2); maxLines = 1; setPadding(px(10f), 0, 0, 0) }
        private val about = TextView(a).apply { textSize = 12.5f; setTextColor(Ui.TEXT2); maxLines = 2; ellipsize = TextUtils.TruncateAt.END }

        init {
            gravity = Gravity.CENTER_VERTICAL
            if (state.pkg == null) background = Ui.ripple(a, 14f)
            minimumHeight = px(52f)
            setPadding(px(4f), px(6f), px(4f), px(6f))
            if (state.pkg == null) addView(icon, LayoutParams(px(36f), px(36f)))
            addView(LinearLayout(a).apply {
                orientation = VERTICAL
                setPadding(if (state.pkg == null) px(12f) else 0, 0, 0, 0)
                // «noticed at …» is long: with a large font nothing would be left for the name beside it
                if (kit.roomy) addView(LinearLayout(a).apply { addView(name, LayoutParams(0, -2, 1f)); addView(time) })
                else { addView(name); addView(time.apply { setPadding(0, 0, 0, 0) }) }
                addView(about)
            }, LayoutParams(0, -2, 1f))
        }

        fun show(e: History.Event) {
            val app = AppInfo(e.label, e.pkg, installer = e.installer, initiator = e.initiator)
            val one = state.pkg != null
            if (!one) icon.setImageBitmap(Icons.get(a, e.pkg, px(36f)) { adapter.notifyDataSetChanged() } ?: Icons.letter(a, app, px(36f)))
            name.text = if (one) a.getString(title(e.kind)) else e.label
            if (one) name.setTextColor(color(e.kind))
            val at = timeFmt.format(Date(e.time))
            time.text = if (e.noticed) a.getString(R.string.hi_noticed_at, at) else at
            about.text = SpannableStringBuilder().apply {
                if (!one) append(a.getString(title(e.kind)), ForegroundColorSpan(color(e.kind)), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                for (s in listOf(History.versions(e, Ui::versionShort), a.sourceText(app))) if (s.isNotEmpty()) append(if (isEmpty()) "" else " · ").append(s)
            }
        }
    }
}
