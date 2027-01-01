package io.github.xtratter.appshelf

import io.github.xtratter.uikit.Haptics
import io.github.xtratter.uikit.Help
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.Toast

/**
 * Which apps go into the saved list. There are two ways to choose them, «Apps in the list» (ticked apps) and «Apps with
 * tags» (ticked tags); each remembers its own ticks, and the one confirmed last makes the list. The «left out» marks are a
 * third, separate thing: no choice changes them, and a marked app is neither offered nor saved either way.
 */
object SaveChoice {
    /** How many apps are [saved] of all in [total]; left out ones are in neither. */
    private class Count(val saved: Int, val total: Int)

    /** Apps of this phone, also while another list is open. */
    private fun all(a: MainActivity) = a.installed.orEmpty().filter { a.prefs.showSystem || !it.system }

    /** Those the saved list can be made of: the left out ones are not even offered. */
    private fun offered(a: MainActivity) = all(a).filter { it.pkg !in a.prefs.excluded }

    /** Names of the tags that make the list now; empty — it is made of the ticked apps. */
    fun tags(a: MainActivity): List<String> = TagStore.chosen(a, a.prefs).second

    private fun count(a: MainActivity, tagged: Set<String>?, skipped: Set<String>) =
        offered(a).let { Count(ListFile.chosen(it, true, emptySet(), tagged = tagged, skipped = skipped).size, it.size) }

    private fun byApps(a: MainActivity, skipped: Set<String> = a.prefs.saveSkipped) = count(a, null, skipped)
    private fun byTags(a: MainActivity, names: Collection<String>) = count(a, TagStore.book(a).withAny(names).orEmpty(), emptySet())
    private fun now(a: MainActivity) = tags(a).let { if (it.isEmpty()) byApps(a) else byTags(a, it) }

    // ---------- Save → the choice ----------

    /** Is there nothing to save, as chosen now? */
    fun empty(a: MainActivity): Boolean = now(a).saved == 0

    /** Do [save], or say that there is nothing to save. */
    fun orTell(a: MainActivity, save: () -> Unit) {
        if (a.installed == null) loading(a) else if (empty(a)) nothing(a) else save()
    }

    /** The apps are still being read: nothing is known about them yet. */
    private fun loading(a: MainActivity) = Toast.makeText(a, R.string.loading, Toast.LENGTH_SHORT).show()

    private fun nothing(a: MainActivity) {
        Haptics.play(Haptics.Kind.ERROR)
        Toast.makeText(a, R.string.sc_none, Toast.LENGTH_LONG).show()
    }

    /** How many of the apps shown are marked as left out. */
    private fun leftOut(a: MainActivity) = all(a).count { it.pkg in a.prefs.excluded }

    /** What the page «Save» says about the choice, and whether there is nothing to save. */
    fun scope(a: MainActivity): Pair<String, Boolean> {
        if (a.installed == null) return a.getString(R.string.loading) to false
        val names = tags(a)
        val n = now(a)
        val text = when (SaveRows.scope(n.saved, n.total, names.isNotEmpty())) {
            SaveScope.EMPTY -> return a.getString(R.string.sc_none) to true
            SaveScope.TAGS -> a.getString(R.string.tg_saved_only, names.joinToString(", "), n.saved, n.total)
            SaveScope.SOME -> a.getString(R.string.sc_apps_line, n.saved, n.total)
            SaveScope.ALL -> a.getString(R.string.sv_scope_all, n.total)
        }
        // else the number would not fit the one on the main screen
        val out = leftOut(a)
        return (if (out > 0) a.getString(R.string.sv_scope_out, text, out) else text) to false
    }

    /**
     * The window «What goes into the list»: the two ways to choose, with a mark at the one in use, and the «left out» marks. Each opens
     * its checklist. While there is only one way and nothing is left out, that checklist comes at once.
     */
    fun choose(a: MainActivity) {
        if (a.installed == null) return loading(a)
        val hasTags = TagStore.book(a).tags.isNotEmpty()
        val out = leftOut(a)
        if (!hasTags && out == 0) return pickApps(a)
        val kit = DialogKit(a)
        val box = TagDialogs.box(kit, a.getString(R.string.sc_choose)).apply { clipToPadding = false }
        val dialog = AlertDialog.Builder(a).setView(ScrollView(a).apply { addView(box) }).setNegativeButton(R.string.close, null).create()
        val byTags = tags(a).isNotEmpty()
        val empty = empty(a)
        fun mark(on: Boolean) = RadioButton(a).apply {
            isChecked = on; isClickable = false; isFocusable = false
            buttonTintList = ColorStateList.valueOf(Ui.primary)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            // wider than an icon, with empty edges: the circle stands where the icons do
            layoutParams = LinearLayout.LayoutParams(kit.px(32f), kit.px(32f)).apply { marginStart = -kit.px(4f); marginEnd = -kit.px(4f) }
        }
        fun way(on: Boolean, title: Int, sub: String, help: Int, pick: () -> Unit) = box.addView(SaveDialog.inWindow(kit, kit.row(mark(on), a.getString(title), sub,
            if (on && empty) Ui.WARN else Ui.TEXT2, chevron = true) { dialog.dismiss(); pick() }.apply {
            isSelected = on   // for TalkBack, which does not get the mark
            Help.attach(this, title, help)
        }, if (box.childCount == 1) 8f else 0f))
        way(!byTags, R.string.select_title, appsText(a), R.string.h_apps_in_list) { pickApps(a) }
        if (hasTags) way(byTags, R.string.tg_m_save, tagsText(a), R.string.h_tag_save) { pickTags(a) }
        box.addView(kit.divider())
        box.addView(SaveDialog.inWindow(kit, kit.row(kit.icon(R.drawable.ic_leave_out, Ui.primary, 24f), a.getString(R.string.sc_out_title),
            if (out > 0) a.getString(R.string.sc_out_sub, out) else a.getString(R.string.sc_out_none), chevron = true) { dialog.dismiss(); pickLeftOut(a) }
            .apply { Help.attach(this, R.string.sc_out_title, R.string.h_sc_out) }))
        dialog.show()
        Ui.glassDialog(dialog)
        Ui.opaqueWithoutBlur(dialog)
    }

    /** What «Apps in the list» says about itself. */
    fun appsText(a: MainActivity): String {
        val n = byApps(a)
        return if (tags(a).isEmpty()) a.getString(R.string.select_sub, n.saved, n.total)
        else a.getString(R.string.tg_some, n.saved, n.total)   // the other way is used: the check mark shows it
    }

    /** What «Apps with tags» says about itself. */
    fun tagsText(a: MainActivity): String {
        val names = TagStore.book(a).known(a.prefs.saveTags).map { it.name }
        val list = names.joinToString(", ")
        return when {
            names.isEmpty() -> a.getString(R.string.tg_saved_all)
            tags(a).isEmpty() -> list
            else -> byTags(a, names).let { a.getString(R.string.tg_saved_only, list, it.saved, it.total) }
        }
    }

    /** Tick single apps (the left out ones are not there, but their ticks are remembered). The ticks of tags stay as they are, but do not count any more. */
    fun pickApps(a: MainActivity) {
        val apps = ListFile.sorted(offered(a)).ifEmpty { return nothing(a) }
        val text = if (tags(a).isEmpty()) R.string.select_count else R.string.select_count_tags
        SelectDialog.show(a, apps, a.prefs.saveSkipped, count = text) { skipped ->
            a.prefs.chooseApps(skipped)
            a.refresh()
            a.localBackupOnLaunch()
        }
    }

    /** Tick the tags whose apps go into the saved list; with none, the ticked apps do. */
    fun pickTags(a: MainActivity) {
        val kit = DialogKit(a)
        if (a.installed == null) return
        val book = TagStore.book(a)
        val counts = a.tagCounts(offered(a))
        val on = book.known(a.prefs.saveTags).toHashSet()
        val box = TagDialogs.box(kit, a.getString(R.string.tg_m_save))
        val counter = kit.label("", top = 4f)
        box.addView(counter)
        val checks = book.tags.map { t ->
            t to CheckBox(a).apply { isClickable = false; isFocusable = false; buttonTintList = ColorStateList.valueOf(Ui.primary) }
        }
        val dialog = AlertDialog.Builder(a).setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton(R.string.done) { _, _ ->
                a.prefs.chooseTags(on.mapTo(HashSet()) { it.name })
                a.refresh()
                a.localBackupOnLaunch()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.select_all, null)
            .create()
        fun refresh() {
            for ((t, c) in checks) c.isChecked = t in on
            val n = byTags(a, on.map { it.name })
            counter.text = if (on.isEmpty()) a.getString(R.string.tg_saved_none) else a.getString(R.string.tg_saved_count, n.saved, n.total)
            counter.setTextColor(if (on.isNotEmpty() && n.saved == 0) Ui.WARN else Ui.TEXT2)
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setText(if (on.size == book.tags.size) R.string.select_none else R.string.select_all)
        }
        for ((t, c) in checks) box.addView(TagDialogs.row(kit, t.name, t.color) { if (!on.remove(t)) on += t; refresh() }.apply {
            addView(kit.label((counts[t] ?: 0).toString(), 14f, Ui.TEXT3).apply { setPadding(kit.px(12f), 0, kit.px(4f), 0) })
            addView(c)
        })
        dialog.show()
        Ui.glassDialog(dialog)
        // must not close the window, so the listener is set after show()
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            if (on.size == book.tags.size) on.clear() else on += book.tags
            refresh()
        }
        refresh()
    }

    // ---------- «left out» marks and the summary ----------

    /** Which apps are marked as left out: here the ticked ones are marked. Marks of hidden system apps stay. */
    fun pickLeftOut(a: MainActivity) {
        val apps = ListFile.sorted(all(a)).ifEmpty { return }
        val pkgs = apps.mapTo(HashSet()) { it.pkg }
        val out = a.prefs.excluded
        SelectDialog.show(a, apps, pkgs - out, a.getString(R.string.sc_out_title), R.string.sc_out_count) { unmarked ->
            a.setExcluded((out - pkgs) + (pkgs - unmarked))
        }
    }

    /** For the summary: the choice, with a button that changes it; null — all apps are chosen. */
    fun row(a: MainActivity): View? {
        val names = tags(a)
        val n = now(a)
        val color = if (n.saved == 0) Ui.heroWarn else Ui.onHero
        return when {
            names.isNotEmpty() -> DialogKit(a).action(a.getString(R.string.tg_saved_line, names.joinToString(", "), n.saved), color,
                R.string.change, R.string.tg_m_save, R.string.h_tag_save) { pickTags(a) }
            n.saved < n.total -> DialogKit(a).action(a.getString(R.string.sc_apps_line, n.saved, n.total), color,
                R.string.change, R.string.select_title, R.string.h_apps_in_list) { pickApps(a) }
            else -> null
        }
    }

    // ---------- changes that the user did not make for the saved list ----------

    /** Do [work]; true — the list is made by tags, and it now has other apps or is made by other tags. */
    fun changedBy(a: MainActivity, work: () -> Unit): Boolean {
        fun state() = tags(a) to ListFile.chosen(offered(a), true, emptySet(), tagged = TagStore.book(a).withAny(tags(a))).mapTo(HashSet()) { it.pkg }
        val before = state()
        work()
        return a.installed != null && tags(a).isNotEmpty() && state() != before
    }

    /** Say which apps go into the saved list now. */
    fun tell(a: MainActivity) {
        val n = now(a)
        AlertDialog.Builder(a).setTitle(R.string.tg_m_save)
            .setMessage(a.getString(R.string.tg_limit_now, tags(a).joinToString(", "), n.saved, n.total))
            .setPositiveButton(android.R.string.ok, null)
            .setNeutralButton(R.string.tg_limit_change) { _, _ -> pickTags(a) }
            .show().also { Ui.glassDialog(it) }
    }
}
