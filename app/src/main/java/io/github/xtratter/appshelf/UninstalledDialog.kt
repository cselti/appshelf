package io.github.xtratter.appshelf

import android.app.AlertDialog
import android.content.res.ColorStateList
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Toast
import io.github.xtratter.uikit.Haptics

/** The uninstalled apps of the app list: the window with their settings, and «Forget». What it deletes is decided in [Forget]; which apps are forgotten is kept in [HistoryStore]. */
internal object UninstalledDialog {
    fun settings(a: MainActivity) {
        val kit = DialogKit(a)
        val box = TagDialogs.box(kit, a.getString(R.string.gn_title))
        val scopes = RadioGroup(a)
        // without the list there is nothing to forget an app from
        fun enable() {
            val on = a.prefs.showUninstalled
            scopes.alpha = if (on) 1f else 0.5f
            for (i in 0 until scopes.childCount) scopes.getChildAt(i).isEnabled = on
        }
        box.addView(kit.switch(R.string.gn_show, a.prefs.showUninstalled) { a.prefs.showUninstalled = it; enable(); a.refresh() }, kit.gap(6f))
        box.addView(kit.label(a.getString(R.string.gn_show_sub)))
        box.addView(kit.divider())
        box.addView(kit.label(a.getString(R.string.gn_scope), 14f, Ui.primary, 4f).apply { typeface = Ui.medium })
        for (s in ForgetScope.entries) scopes.addView(RadioButton(a).apply {
            id = View.generateViewId()
            text = SpannableStringBuilder(a.getString(title(s))).append("\n").apply {
                val from = length
                append(a.getString(about(s)))
                setSpan(RelativeSizeSpan(0.82f), from, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(ForegroundColorSpan(if (s == ForgetScope.LIST) Ui.TEXT2 else Ui.WARN), from, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            textSize = 16f; setTextColor(Ui.TEXT); buttonTintList = ColorStateList.valueOf(Ui.primary)
            minHeight = kit.px(48f)
            setPadding(kit.px(6f), kit.px(8f), 0, kit.px(8f))
            isChecked = s == a.prefs.forgetScope
            setOnClickListener { a.prefs.forgetScope = s }
        }, LinearLayout.LayoutParams(-1, -2))
        box.addView(scopes)
        enable()
        AlertDialog.Builder(a).setView(ScrollView(a).apply { addView(box) }).setPositiveButton(R.string.done, null)
            .show().also { Ui.glassDialog(it); Ui.opaqueWithoutBlur(it) }
    }

    private fun title(s: ForgetScope) = when (s) {
        ForgetScope.LIST -> R.string.gn_list
        ForgetScope.HISTORY -> R.string.gn_history
        ForgetScope.ALL -> R.string.gn_everything
    }

    private fun about(s: ForgetScope) = when (s) {
        ForgetScope.LIST -> R.string.gn_list_about
        ForgetScope.HISTORY -> R.string.gn_history_about
        ForgetScope.ALL -> R.string.gn_everything_about
    }

    private fun title(k: Kept) = when (k) {
        Kept.ENTRIES -> R.string.gn_k_entries
        Kept.NOTES -> R.string.gn_k_notes
        Kept.TAGS -> R.string.tg_title
        Kept.RATES -> R.string.gn_k_rates
        Kept.FAVORITES -> R.string.gn_k_favorites
        Kept.LINKS -> R.string.gn_k_links
    }

    /** Ask, saying what will be deleted, then forget the uninstalled [apps]; [done] is called when the user has agreed. */
    fun forget(a: MainActivity, apps: List<AppInfo>, done: () -> Unit = {}) {
        if (apps.isEmpty()) return
        val scope = a.prefs.forgetScope
        val pkgs = apps.map { it.pkg }
        Thread {
            val entries = if (scope == ForgetScope.LIST) emptyMap() else runCatching { HistoryStore.counts(a) }.getOrNull()
            a.ui {
                // without the numbers the question would not say what is deleted
                if (entries == null) return@ui failed(a, R.string.hi_e_read)
                val lost = Forget.lost(pkgs, scope, entries, TagStore.book(a), ReviewStore.book(a), LinkStore.mine(a))
                val text = listOfNotNull(
                    if (scope == ForgetScope.LIST) a.getString(R.string.gn_ask_list)
                    else a.getString(R.string.gn_ask_lost) + lost.entries.joinToString("") { (k, n) -> "\n•\u00A0" + a.getString(title(k)) + ": " + n },
                    if (lost.keys.any { it.shared } && LinkStore.shared(a)) a.getString(R.string.gn_ask_shared) else null,
                    // last: many names must not push out of sight what is deleted
                    if (apps.size > 1) apps.joinToString(", ") { it.label } else null)
                AlertDialog.Builder(a)
                    .setTitle(apps.singleOrNull()?.let { a.getString(R.string.gn_ask, it.label) } ?: a.resources.getQuantityString(R.plurals.gn_ask_n, apps.size, apps.size))
                    .setMessage(text.joinToString("\n\n"))
                    .setPositiveButton(R.string.gn_forget) { _, _ -> write(a) { delete(a, pkgs, scope) }; done() }
                    .setNegativeButton(R.string.cancel, null)
                    .show().also { Ui.glassDialog(it); Ui.opaqueWithoutBlur(it) }
            }
        }.start()
    }

    /** Undo «Forget» for an app that the history still knows. */
    fun recall(a: MainActivity, pkg: String) = write(a) { HistoryStore.recall(a, pkg) }

    /** What the user has added goes first: if that cannot be written, the app stays in the list, and «Forget» can be tried again. */
    private fun delete(a: MainActivity, asked: List<String>, scope: ForgetScope): Boolean {
        // the question may have been open while an app was installed again: it keeps everything
        val pkgs = asked.filter { !Apps.isInstalled(a, it) }
        if (pkgs.isEmpty()) return true
        if (scope == ForgetScope.ALL) {
            val ok = TagStore.change(a) { b, now -> Tags.clear(b, pkgs, now) } && LinkStore.clear(a, pkgs) && ReviewStore.clear(a, pkgs)   // the last one also sends the links
            if (!ok) return false
        }
        return HistoryStore.forget(a, pkgs, entries = scope != ForgetScope.LIST)
    }

    /** Do [work] in the background. The list is drawn again when the history tells that it has changed. */
    private fun write(a: MainActivity, work: () -> Boolean) {
        Thread {
            if (!work()) a.runOnUiThread {
                val h = liveHost(a) ?: return@runOnUiThread
                h.refresh()   // a part of it may be written
                failed(h, R.string.gn_e_write)
            }
        }.start()
    }

    private fun failed(a: MainActivity, text: Int) {
        Haptics.play(Haptics.Kind.ERROR)
        Toast.makeText(a, text, Toast.LENGTH_LONG).show()
    }
}
