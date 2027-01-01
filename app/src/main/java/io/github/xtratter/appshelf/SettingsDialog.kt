package io.github.xtratter.appshelf

import io.github.xtratter.uikit.Haptics
import io.github.xtratter.uikit.Help
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.widget.CheckBox
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** «App settings»: save them (to a file, the folder of the local backup or the server, with or without the WebDAV password) and restore them from a [Place]. */
object SettingsDialog {
    fun save(a: MainActivity) {
        val p = Prefs(a)
        val kit = DialogKit(a)
        fun px(v: Float) = kit.px(v)
        val box = TagDialogs.box(kit, a.getString(R.string.st_save)).apply { clipToPadding = false }
        box.addView(TextView(a).apply {
            setText(R.string.st_save_text); textSize = 13.5f; setTextColor(Ui.TEXT2); setLineSpacing(0f, 1.1f)
            setPadding(0, px(6f), 0, px(8f))
        })
        val warn = TextView(a).apply {
            setText(R.string.st_pass_warn); textSize = 12.5f; setTextColor(Ui.WARN); setPadding(px(32f), 0, 0, px(6f))
            visibility = android.view.View.GONE
        }
        val pass = CheckBox(a).apply {
            setText(R.string.st_with_pass); textSize = 15f; setTextColor(Ui.TEXT)
            buttonTintList = ColorStateList.valueOf(Ui.primary)
            isEnabled = p.davPass.isNotEmpty()
            setOnCheckedChangeListener { _, on -> warn.visibility = if (on) android.view.View.VISIBLE else android.view.View.GONE }
        }
        box.addView(pass); box.addView(warn)
        val dialog = AlertDialog.Builder(a).setView(ScrollView(a).apply { addView(box) })
            .setNegativeButton(R.string.cancel, null).create()
        fun send(place: Place, phrase: String?) {
            Thread {
                val r = runCatching { SettingsIO.save(a, place, phrase) }
                a.runOnUiThread {
                    val h = liveHost(a) ?: return@runOnUiThread   // the screen may have been recreated meanwhile
                    if (r.isSuccess) h.refreshSummary()   // the page «Save» says when
                    Haptics.play(if (r.isSuccess) Haptics.Kind.SUCCESS else Haptics.Kind.ERROR)
                    Toast.makeText(h, r.getOrElse { place.error(it) }, Toast.LENGTH_LONG).show()
                }
            }.start()
        }
        /** Where the settings can go; [save] gets the passphrase for the password, null — without it. */
        fun way(icon: Int, title: Int, sub: String, save: (String?) -> Unit) = box.addView(SaveDialog.inWindow(kit,
            kit.row(kit.icon(icon, Ui.primary, 24f), a.getString(title), sub) {
                dialog.dismiss()
                if (pass.isChecked) PassphraseDialog.askNew(a) { save(it) } else save(null)
            }.apply { Help.attach(this, R.string.sec_settings, R.string.h_sv_settings) }))
        way(R.drawable.ic_file, R.string.st_to_file, a.getString(R.string.st_to_file_sub)) { a.saveSettingsFile(it) }
        Places.folder(a)?.let { place -> way(R.drawable.ic_folder, R.string.st_to_folder, FolderFiles.settingsName(place.me)) { send(place, it) } }
        Places.server(a)?.let { place -> way(R.drawable.ic_cloud, R.string.st_to_server, place.me + "/" + SettingsIO.DAV_FILE) { send(place, it) } }
        dialog.show()
        Ui.glassDialog(dialog)
        Ui.opaqueWithoutBlur(dialog)
    }

    /**
     * Settings of a phone in the [place]: choose the phone, then they are applied. [done] is called when the phones are
     * there or it has failed; false — the user does not wait for them any more, so no window is opened.
     */
    internal fun from(a: MainActivity, place: Place, done: () -> Boolean) {
        Thread {
            val r = runCatching { place.settings() }
            a.ui {
                if (!done()) return@ui
                val files = r.getOrElse { e -> SyncDialog.failed(a, R.string.st_restore, place, e); return@ui }
                if (files.isEmpty()) {
                    Toast.makeText(a, if (place is FolderPlace) R.string.st_none_in_folder else R.string.st_none_on_server, Toast.LENGTH_LONG).show()
                    return@ui
                }
                AlertDialog.Builder(a).setTitle(R.string.st_pick_phone)
                    .setItems(files.map { it.phone }.toTypedArray()) { _, i ->
                        Thread {
                            val text = runCatching { place.read(files[i]) }
                            a.ui {
                                text.onSuccess { a.importSettings(it) }
                                    .onFailure { e -> Toast.makeText(a, place.error(e), Toast.LENGTH_LONG).show() }
                            }
                        }.start()
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show().also { Ui.glassDialog(it) }
            }
        }.start()
    }
}
