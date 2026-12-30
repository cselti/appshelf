package io.github.xtratter.appshelf

import io.github.xtratter.uikit.Haptics
import io.github.xtratter.uikit.Help
import android.app.AlertDialog
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The windows «Save» and «Restore» of the menu ≡. Save: what is protected and when, what can be saved now, and the folded
 * «Automation» and «What to save». Restore: a list or the settings, from a file or from the server.
 */
object SaveDialog {
    /** What both windows are made of: a title, and cards that close the window and then do what they say. */
    private class Frame(private val a: MainActivity, title: Int) {
        val kit = DialogKit(a)
        val box = TagDialogs.box(kit, a.getString(title))
        private val dialog = AlertDialog.Builder(a)
            .setView(ScrollView(a).apply { addView(box) })
            .setNegativeButton(R.string.close, null)
            .create()

        /** A card in [parent] with a title and under it [sub], which is returned to change it later; [help] is for a long press. */
        fun card(parent: LinearLayout, title: Int, sub: String, help: Int, on: Boolean = false, warn: Boolean = false, action: () -> Unit): TextView {
            val subView = TextView(a)
            parent.addView(LinearLayout(a).apply {
                Help.attach(this, title, help)
                orientation = LinearLayout.VERTICAL
                background = GlassDrawable(a, 18f)
                foreground = Ui.ripple(a, 18f)
                setPadding(kit.px(16f), kit.px(12f), kit.px(16f), kit.px(12f))
                addView(TextView(a).apply {
                    text = a.getString(title) + if (on) "  ✓" else ""
                    textSize = 16f; typeface = Ui.medium; setTextColor(Ui.TEXT)
                })
                addView(subView.apply {
                    text = sub; textSize = 13f; setLineSpacing(0f, 1.1f)
                    setTextColor(when { warn -> Ui.WARN; on -> Ui.primary; else -> Ui.TEXT2 })
                    setPadding(0, kit.px(2f), 0, 0)
                })
                setOnClickListener { dialog.dismiss(); action() }
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = kit.px(8f) })
            return subView
        }

        /** One card with a row for each of [actions]. */
        fun rows(actions: List<Pair<String, () -> Unit>>) = box.addView(LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            background = GlassDrawable(a, 22f)
            setPadding(kit.px(4f), kit.px(4f), kit.px(4f), kit.px(4f))
            for ((title, action) in actions) addView(TextView(a).apply {
                text = title; textSize = 16f; setTextColor(Ui.TEXT)
                gravity = Gravity.CENTER_VERTICAL
                minHeight = kit.px(48f)
                setPadding(kit.px(12f), kit.px(6f), kit.px(12f), kit.px(6f))
                background = Ui.ripple(a, 18f)
                setOnClickListener { dialog.dismiss(); action() }
            }, LinearLayout.LayoutParams(-1, -2))
        }, kit.gap(10f))

        /** A block that opens and closes with a tap on its title; closed at first. */
        fun section(title: Int, fill: (LinearLayout) -> Unit) {
            val body = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
            box.addView(TextView(a).apply {
                textSize = 14f; typeface = Ui.medium; setTextColor(Ui.primary)
                setPadding(kit.px(4f), kit.px(14f), 0, kit.px(8f))
                fun label() { text = (if (body.visibility == View.VISIBLE) "▾  " else "▸  ") + a.getString(title) }
                label()
                setOnClickListener {
                    body.visibility = if (body.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                    label(); Haptics.play(Haptics.Kind.TICK)
                }
            })
            box.addView(body)
            fill(body)
        }

        fun show() {
            dialog.show()
            Ui.glassDialog(dialog)
        }
    }

    /** «Save». */
    fun show(a: MainActivity) {
        if (a.installed == null) return
        val p = Prefs(a)
        val f = Frame(a, R.string.sv_save)
        val kit = f.kit
        val fmt = SimpleDateFormat("d MMM, HH:mm", Locale.getDefault())
        fun whenText(ms: Long) = if (ms > 0) fmt.format(Date(ms)) else ""

        // ---------- what is protected ----------
        val status = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            background = GlassDrawable(a, 22f)
            setPadding(kit.px(16f), kit.px(12f), kit.px(16f), kit.px(12f))
        }
        fun statusLine(ok: Boolean, text: String) = status.addView(TextView(a).apply {
            this.text = (if (ok) "✓  " else "○  ") + text
            textSize = 14f; setLineSpacing(0f, 1.1f)
            setTextColor(if (ok) Ui.TEXT else Ui.TEXT3)
            setPadding(0, kit.px(3f), 0, kit.px(3f))
        })
        statusLine(p.lastSaved > 0, if (p.lastSaved > 0) a.getString(R.string.sv_list_ok, whenText(p.lastSaved), p.lastSavedName)
            else a.getString(R.string.sv_list_none))
        val apkOn = ApkBackup.dest(p) != null
        statusLine(p.apkLast > 0, when {
            p.apkLast > 0 -> a.getString(R.string.sv_apk_ok, p.apkLastCount, whenText(p.apkLast))
            apkOn -> a.getString(R.string.sv_apk_never)
            else -> a.getString(R.string.sv_apk_off)
        })
        statusLine(p.settingsSaved > 0, if (p.settingsSaved > 0) a.getString(R.string.sv_settings_ok, whenText(p.settingsSaved))
            else a.getString(R.string.sv_settings_none))
        a.syncLine()?.takeIf { it.second }?.let { (line, _) ->
            status.addView(TextView(a).apply { text = line; textSize = 13f; setTextColor(Ui.WARN); setPadding(0, kit.px(4f), 0, 0) })
        }
        a.localBackupLine()?.takeIf { it.second }?.let { (line, _) ->
            status.addView(TextView(a).apply { text = line; textSize = 13f; setTextColor(Ui.WARN); setPadding(0, kit.px(4f), 0, 0) })
        }
        Help.attach(status, R.string.h_status_t, R.string.h_status)
        f.box.addView(status, kit.gap(12f))

        f.rows(saveActions(a))

        f.section(R.string.sv_auto) { b ->
            val sync = a.syncLine()
            f.card(b, R.string.dav_title, when {
                sync != null -> sync.first.removePrefix("WebDAV: ")
                p.davUrl.isNotEmpty() -> a.getString(R.string.dav_sub_manual)
                else -> a.getString(R.string.dav_sub_off)
            }, R.string.h_dav, on = sync != null && !sync.second, warn = sync?.second == true) { SyncDialog.show(a) }
            val local = a.localBackupLine()
            val hasTarget = LocalBackup.target(p) != null
            fun localSub(name: String) = when {
                local != null -> local.first.removePrefix(a.getString(R.string.lb_line_prefix))
                !hasTarget -> a.getString(R.string.lb_sub_off)
                else -> a.getString(if (p.localOnLaunch) R.string.lb_sub_launch else R.string.lb_sub_manual, name)
            }
            val localOn = local?.second != true && (local != null || (p.localOnLaunch && hasTarget))
            val localView = f.card(b, R.string.lb_title, localSub("…"), R.string.h_local_backup, on = localOn, warn = local?.second == true) { LocalBackupDialog.show(a) }
            // The name comes from the storage provider, which may be slow (a cloud drive)
            if (local == null && hasTarget) Thread {
                val name = LocalBackup.targetDisplayName(a, p) ?: return@Thread
                a.ui { localView.text = localSub(name) }
            }.start()
            f.card(b, R.string.bk_title, when (ApkBackup.dest(p)) {
                ApkBackup.Dest.WEBDAV -> a.getString(R.string.bk_sub_webdav)
                ApkBackup.Dest.FOLDER -> a.getString(R.string.bk_sub_folder)
                null -> a.getString(R.string.bk_sub_off)
            }, R.string.h_apk, on = apkOn) { ApkBackupDialog.show(a) }
        }
        f.section(R.string.sv_what) { b ->
            // two ways to choose, each with its own ticks: the one that makes the list now has the check mark
            val byTags = SaveChoice.tags(a).isNotEmpty()
            val hasTags = TagStore.book(a).tags.isNotEmpty()
            val empty = SaveChoice.empty(a)
            f.card(b, R.string.select_title, SaveChoice.appsText(a), R.string.h_apps_in_list, on = hasTags && !byTags, warn = !byTags && empty) { SaveChoice.pickApps(a) { show(a) } }
            if (hasTags) f.card(b, R.string.tg_m_save, SaveChoice.tagsText(a), R.string.h_tag_save, on = byTags, warn = byTags && empty) { SaveChoice.pickTags(a) { show(a) } }
        }

        f.show()
    }

    /** What can be saved now, and where: only the places that are set up. */
    private fun saveActions(a: MainActivity): List<Pair<String, () -> Unit>> {
        val p = Prefs(a)
        val items = ArrayList<Pair<String, () -> Unit>>()
        items += a.getString(R.string.sv_m_file) to { SaveChoice.orTell(a) { a.saveToFile() } }
        items += a.getString(R.string.sv_m_share) to { SaveChoice.orTell(a) { a.share() } }
        if (p.davUrl.isNotEmpty()) items += a.getString(R.string.sv_m_server) to {
            Toast.makeText(a, R.string.dav_connecting, Toast.LENGTH_SHORT).show()
            Thread {
                val r = Sync.run(a)
                a.ui {
                    Haptics.play(if (r.ok) Haptics.Kind.SUCCESS else Haptics.Kind.ERROR)
                    Toast.makeText(a, if (r.ok) a.getString(R.string.sv_sent, r.message) else r.message, Toast.LENGTH_LONG).show()
                    a.refreshSummary()
                }
            }.start()
        }
        if (LocalBackup.target(p) != null) items += a.getString(R.string.sv_m_local) to {
            Toast.makeText(a, R.string.lb_saving, Toast.LENGTH_SHORT).show()
            val app = a.applicationContext
            Thread {
                val r = LocalBackup.run(app)
                a.ui {
                    Haptics.play(if (r.ok) Haptics.Kind.SUCCESS else Haptics.Kind.ERROR)
                    Toast.makeText(a, if (r.ok) a.getString(R.string.saved_to, r.message) else a.getString(R.string.save_failed, r.message),
                        Toast.LENGTH_LONG).show()
                    a.refreshSummary()
                }
            }.start()
        }
        if (ApkBackup.dest(p) != null) items += a.getString(R.string.sv_m_apk) to { ApkBackupDialog.runNow(a) }
        items += a.getString(R.string.sv_m_settings) to { SettingsDialog.save(a) }
        val withLinks = LinkStore.mine(a).count { it.value.links.isNotEmpty() }
        if (withLinks > 0) items += a.getString(R.string.links_export) to { a.exportLinks() }
        return items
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
        menu(a, a.selectionTitle(apps.size, tag), listOf(
            a.getString(R.string.sv_m_file) to { a.saveToFile(pkgs, tag) },
            a.getString(R.string.sel_save_apk, copies) to { ApkBackupDialog.runNow(a, pkgs) },
        ))
    }

    /** «Restore». */
    fun restore(a: MainActivity) {
        if (a.installed == null) return   // all apps of an opened list would look missing
        val f = Frame(a, R.string.sv_restore)
        val cards = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        f.box.addView(cards, f.kit.gap(12f))
        fun card(title: Int, sub: Int, action: () -> Unit) = f.card(cards, title, a.getString(sub), R.string.h_restore, action = action)
        card(R.string.sv_r_list_file, R.string.open_file_sub) { a.openList() }
        // the way to a list from the old phone, so it is shown on a new one too, before the server is set up
        if (Prefs(a).davUrl.isNotEmpty()) card(R.string.sv_r_list_server, R.string.open_server_sub) { ServerLists.open(a) }
        else card(R.string.sv_r_list_server, R.string.open_server_off) { SyncDialog.show(a) }
        card(R.string.sv_r_settings, R.string.st_restore_sub) { SettingsDialog.restore(a) }
        f.show()
    }

    private fun menu(a: MainActivity, title: String, items: List<Pair<String, () -> Unit>>) {
        AlertDialog.Builder(a).setTitle(title)
            .setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }
            .setNegativeButton(android.R.string.cancel, null)
            .show().also { Ui.glassDialog(it) }
    }
}
