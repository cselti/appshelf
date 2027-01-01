package io.github.xtratter.appshelf

import io.github.xtratter.uikit.Haptics
import io.github.xtratter.uikit.Help
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.random.Random

/** Windows for tags: all tags, the menu of one, its name and colour, its apps, and the checklist of tags for an app or several. */
object TagDialogs {
    internal fun box(kit: DialogKit, title: String, sub: String? = null) = LinearLayout(kit.a).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(kit.px(22f), kit.px(22f), kit.px(22f), kit.px(4f))
        addView(TextView(kit.a).apply { text = title; textSize = 20f; typeface = Ui.medium; setTextColor(Ui.TEXT) })
        if (sub != null) addView(kit.label(sub, top = 2f))
    }

    /** A row with the tag's colour and name; more views can be added on the right. */
    internal fun row(kit: DialogKit, name: String, color: Int?, click: () -> Unit) = LinearLayout(kit.a).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = kit.px(52f)
        background = Ui.ripple(kit.a, 14f)
        setPadding(kit.px(6f), 0, kit.px(6f), 0)
        addView(TextView(kit.a).apply {
            text = name; textSize = 16f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            setTextColor(if (color == null) Ui.primary else Ui.TEXT)
            if (color != null) {
                setCompoundDrawablesRelativeWithIntrinsicBounds(dot(kit.a, color, 14f), null, null, null)
                compoundDrawablePadding = kit.px(14f)
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        setOnClickListener { click() }
    }

    /** All tags with the number of their apps. */
    fun manage(a: MainActivity) {
        val kit = DialogKit(a)
        val tags = TagStore.book(a).tags
        val counts = a.tagCounts(a.current().orEmpty())
        val goneCounts = a.tagCounts(listedGone(a))
        val box = box(kit, a.getString(R.string.tg_title), if (tags.isEmpty()) a.getString(R.string.tg_none) else null)
        val dialog = AlertDialog.Builder(a).setView(ScrollView(a).apply { addView(box) })
            .setNegativeButton(R.string.close, null).create()
        for (t in tags) box.addView(row(kit, t.name, t.color) { dialog.dismiss(); menu(a, t.name) { manage(a) } }.apply {
            val n = counts[t] ?: 0
            addView(kit.label(goneCounts[t]?.let { a.getString(R.string.tg_count_gone, n, it) } ?: n.toString(), 15f).apply { setPadding(kit.px(12f), 0, 0, 0) })
        })
        box.addView(row(kit, a.getString(R.string.tg_new), null) { dialog.dismiss(); edit(a, null) { manage(a) } })
        // only while there is something to suggest: a row that leads nowhere would be worse than none
        val suggested = SuggestDialog.found(a).sumOf { it.apps.size }
        val item = if (suggested > 0) a.getString(R.string.sg_item, suggested) else a.getString(R.string.sg_item_ask)
        if (suggested > 0 || PlayDialog.line(a) != null || FdroidDialog.line(a) != null) box.addView(row(kit, item, null) { dialog.dismiss(); SuggestDialog.show(a) { manage(a) } }
            .apply {
                // two lines for a large font: the number at the end must not be cut off
                (getChildAt(0) as TextView).maxLines = 2
                Help.attach(this, R.string.sg_title, R.string.h_suggest)
            })
        dialog.show()
        Ui.glassDialog(dialog)
    }

    /** The uninstalled apps whose tags the user can see: none while they are switched off or a saved list is open. */
    private fun listedGone(a: MainActivity) = if (a.restore != null || !a.prefs.showUninstalled) emptyList() else HistoryStore.gone.orEmpty().filter { it.pkg !in a.installedPkgs }

    /** What can be done with the tag [name]; [done] is called after a change. Its apps are those of this phone, so not for an opened list. */
    fun menu(a: MainActivity, name: String, done: () -> Unit = {}) {
        val items = ArrayList<Pair<String, () -> Unit>>()
        items += a.getString(R.string.tg_edit) to { edit(a, name) { done() } }
        if (a.restore == null) {
            items += a.getString(R.string.tg_choose) to { chooseApps(a, name, done) }
            val n = toSave(a, name).size
            if (n > 0) items += a.getString(R.string.tg_save, n) to { SaveDialog.saveSelected(a, toSave(a, name), name) }
        }
        items += a.getString(R.string.lk_delete) to { delete(a, name, done) }
        AlertDialog.Builder(a).setTitle(name)
            .setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }
            .setNegativeButton(R.string.cancel, null)
            .show().also { Ui.glassDialog(it) }
    }

    /** The apps to save for the tag [name]: the visible ones that are not left out of the list. */
    fun toSave(a: MainActivity, name: String): List<AppInfo> {
        val book = TagStore.book(a)
        return a.visible(a.installed.orEmpty()).filter { book.has(it.pkg, name) && it.pkg !in a.prefs.excluded }
    }

    /** Name and colour of the tag [old]; null — a new one, with a colour no other tag has. [done] gets the new name. */
    fun edit(a: MainActivity, old: String?, done: (String) -> Unit = {}) {
        val kit = DialogKit(a)
        val was = old?.let { TagStore.book(a).find(it) }
        if (old != null && was == null) return
        var color = was?.color ?: Tags.freshColor(TagStore.book(a).tags.map { it.color })
        val box = box(kit, a.getString(if (was == null) R.string.tg_new_title else R.string.tg_edit_title))
        val field = kit.field(R.string.tg_name, was?.name.orEmpty(), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        field.filters = arrayOf(InputFilter.LengthFilter(Tags.MAX_NAME))
        box.addView(field, kit.gap(12f))
        val error = kit.label("", 13f, Ui.WARN, 4f).apply { visibility = View.GONE }
        box.addView(error)
        box.addView(kit.label(a.getString(R.string.tg_color), top = 12f))

        val swatches = ArrayList<Pair<Int, TextView>>()
        fun mark() = swatches.forEach { (c, v) -> v.text = if (c == color) "✓" else ""; v.isSelected = c == color }
        val colors = if (color in Tags.PALETTE) Tags.PALETTE else Tags.PALETTE + color
        for (part in colors.chunked(COLUMNS)) box.addView(LinearLayout(a).apply {
            for (i in 0 until COLUMNS) {
                val c = part.getOrNull(i)
                val cell = LinearLayout(a).apply { gravity = Gravity.CENTER }
                if (c != null) cell.addView(TextView(a).apply {
                    gravity = Gravity.CENTER
                    textSize = 17f; typeface = Ui.bold
                    setTextColor(if (bright(c)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt())
                    background = dot(a, c, SWATCH)
                    contentDescription = a.getString(R.string.tg_color_n, colors.indexOf(c) + 1)
                    setOnClickListener { color = c; mark() }
                    swatches += c to this
                }, LinearLayout.LayoutParams(kit.px(SWATCH), kit.px(SWATCH)))
                addView(cell, LinearLayout.LayoutParams(0, kit.px(SWATCH + 10f), 1f))
            }
        })
        mark()

        val dialog = AlertDialog.Builder(a).setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton(R.string.dav_save, null)
            .setNegativeButton(R.string.cancel, null)
            .create()
        dialog.show()
        Ui.glassDialog(dialog)
        focusField(dialog, field, keyboard = was == null)
        // a name that cannot be used must not close the window, so the listener is set after show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val name = Tags.clean(field.text.toString())
            if (!Tags.canName(TagStore.book(a), was?.name, name)) {
                Haptics.play(Haptics.Kind.ERROR)
                error.setText(if (name.isEmpty()) R.string.tg_need_name else R.string.tg_exists)
                error.visibility = View.VISIBLE
                return@setOnClickListener
            }
            if (!TagStore.put(a, was?.name, name, color)) {
                Haptics.play(Haptics.Kind.ERROR)
                error.setText(R.string.tg_not_saved)
                error.visibility = View.VISIBLE
                return@setOnClickListener
            }
            if (was != null) a.tagFilter = Tags.replaced(a.tagFilter, was.name, name)
            dialog.dismiss()
            a.refresh()
            done(name)
        }
    }

    private const val COLUMNS = 7
    private const val SWATCH = 34f

    private fun bright(c: Int) = ((c shr 16 and 0xFF) * 299 + (c shr 8 and 0xFF) * 587 + (c and 0xFF) * 114) / 1000 > 150

    /** Tick the apps of this phone that have the tag [name]. Hidden system apps are not in the checklist and keep their tags. */
    private fun chooseApps(a: MainActivity, name: String, done: () -> Unit) {
        val apps = ListFile.sorted(a.visible(a.installed ?: return))
        val book = TagStore.book(a)
        val without = apps.map { it.pkg }.filterTo(HashSet()) { !book.has(it, name) }
        SelectDialog.show(a, apps, without, a.getString(R.string.tg_apps_title, name), R.string.tg_apps_count) { excluded ->
            assign(a, done) { b, now ->
                Tags.change(Tags.change(b, excluded, emptySet(), setOf(name), now),
                    apps.map { it.pkg }.filter { it !in excluded }, setOf(name), emptySet(), now)
            }
        }
    }

    /** Change which apps have which tags, then [done]. This may change the saved list, so the local backup is updated at once, as after leaving an app out. */
    internal fun assign(a: MainActivity, done: () -> Unit, edit: (TagBook, Long) -> TagBook) {
        val ok = TagStore.change(a, edit)
        a.refresh()
        done()
        if (ok) a.localBackupOnLaunch() else notSaved(a)
    }

    /** The file with the tags cannot be read: how to get them back. */
    fun damaged(a: MainActivity) {
        AlertDialog.Builder(a).setTitle(R.string.tg_title).setMessage(R.string.tg_damaged)
            .setPositiveButton(R.string.ok, null)
            .show().also { Ui.glassDialog(it) }
    }

    private fun notSaved(a: MainActivity) {
        Haptics.play(Haptics.Kind.ERROR)
        Toast.makeText(a, R.string.tg_not_saved, Toast.LENGTH_LONG).show()
    }

    private fun delete(a: MainActivity, name: String, done: () -> Unit) {
        val ticked = SaveChoice.tags(a)
        val left = ticked.filterNot { Tags.same(it, name) }
        val gone = listedGone(a).count { TagStore.book(a).has(it.pkg, name) }
        val text = listOfNotNull(a.getString(R.string.tg_delete_text), if (gone > 0) a.getString(R.string.tg_delete_gone, gone) else null, when {
            left.size == ticked.size -> null
            left.isEmpty() -> a.getString(R.string.tg_delete_limit_off)
            else -> a.getString(R.string.tg_delete_limit_left, left.joinToString(", "))
        })
        AlertDialog.Builder(a)
            .setTitle(a.getString(R.string.tg_delete_title, name))
            .setMessage(text.joinToString("\n\n"))
            .setPositiveButton(R.string.lk_delete) { _, _ ->
                if (TagStore.change(a) { b, now -> Tags.delete(b, name, now) }) {
                    a.tagFilter = Tags.replaced(a.tagFilter, name, null)
                    a.prefs.saveTags = Tags.replaced(a.prefs.saveTags, name, null)
                    a.localBackupOnLaunch()
                } else notSaved(a)
                a.refresh()
                done()
            }
            .setNegativeButton(R.string.cancel, null)
            .show().also { Ui.glassDialog(it) }
    }

    /**
     * Which tags the apps [pkgs] have; [label] says whose tags these are. A tag that only some of the apps have stays as
     * it is until it is tapped. [done] is called when the window is closed with a button.
     * For one app of this phone, the tag that fits its kind ([Suggest.forApp]) comes first, never ticked in advance; if
     * there is no such tag yet, it is created only with «Done».
     */
    fun pick(a: MainActivity, pkgs: Set<String>, label: String, done: () -> Unit = {}) {
        val kit = DialogKit(a)
        val box = box(kit, a.getString(R.string.tg_title), label)
        val rows = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        box.addView(rows)
        /** Tags the user has switched on or off for all [pkgs]; the others do not change. */
        val want = HashMap<String, Boolean>()
        val app = pkgs.singleOrNull()?.takeIf { a.restore == null }?.let { pkg -> a.installed?.firstOrNull { it.pkg == pkg } }
        /** The same every time the rows are made, so that a tag that is not there yet keeps its colour. */
        val seed = Random.nextInt()
        var suggested: Suggestion? = null
        /** Has the user ticked the suggested tag that is not there yet? */
        var create = false
        fun check() = CheckBox(a).apply {
            isClickable = false; isFocusable = false
            buttonTintList = ColorStateList.valueOf(Ui.primary)
        }
        fun fill() {
            rows.removeAllViews()
            val book = TagStore.book(a)
            // nothing to suggest if the app has that tag already
            val hint = app?.let { Suggest.forApp(book, it, SuggestDialog.names(a), SuggestDialog.kind(a), Random(seed)) }?.takeIf { it.new || !book.has(app.pkg, it.tag.name) }
            suggested = hint
            if (book.tags.isEmpty() && hint == null) rows.addView(kit.label(a.getString(R.string.tg_none), color = Ui.TEXT3, top = 6f))
            fun tagRow(t: Tag): View {
                val n = pkgs.count { book.has(it, t.name) }
                val part = kit.label(a.getString(R.string.tg_some, n, pkgs.size), 13f, Ui.TEXT3).apply { setPadding(kit.px(8f), 0, kit.px(4f), 0) }
                val check = check()
                fun on() = want[t.name] ?: (n == pkgs.size)
                fun show() {
                    check.isChecked = on()
                    part.visibility = if (want[t.name] == null && n in 1 until pkgs.size) View.VISIBLE else View.GONE
                }
                show()
                return row(kit, t.name, t.color) { want[t.name] = !on(); show() }.apply { addView(part); addView(check) }
            }
            if (hint != null) {
                rows.addView(kit.label(a.getString(R.string.sg_one), 13f, Ui.TEXT3, top = 6f))
                val first = if (!hint.new) tagRow(hint.tag) else check().let { check ->
                    check.isChecked = create
                    row(kit, hint.tag.name, hint.tag.color) { create = !create; check.isChecked = create }.apply { addView(check) }
                }
                rows.addView(first.apply { Help.attach(this, R.string.tg_title, R.string.h_sg_one) })
                rows.addView(kit.divider())
            }
            for (t in book.tags) if (hint == null || hint.new || t != hint.tag) rows.addView(tagRow(t))
            // on top of this window, so that the ticks set so far are not lost
            rows.addView(row(kit, a.getString(R.string.tg_new), null) { edit(a, null) { want[it] = true; fill() } })
            Haptics.attachAll(rows)
        }
        fill()
        AlertDialog.Builder(a).setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton(R.string.done) { _, _ ->
                assign(a, done) { b, now ->
                    // through Suggest: it creates the tag, and a tag found by its name becomes the one for the kind of app
                    val taken = suggested?.takeIf { if (it.new) create else want[it.tag.name] == true }
                    val with = if (taken == null) b else Suggest.apply(b, listOf(taken), now, untagged = false)
                    Tags.change(with, pkgs, want.filterValues { it }.keys, want.filterValues { !it }.keys, now)
                }
            }
            .setNegativeButton(R.string.cancel) { _, _ -> done() }
            .show().also { Ui.glassDialog(it) }
    }

    /** Load the tags of an opened list ([Tags.load]); say so if this changes what this phone saves. */
    fun load(a: MainActivity, list: Map<String, TagEntry>) {
        if (list.isEmpty()) return
        var ok = true
        val changed = SaveChoice.changedBy(a) { ok = TagStore.change(a) { b, _ -> Tags.load(b, list) } }
        if (!ok) notSaved(a) else if (changed) SaveChoice.tell(a)
    }
}
