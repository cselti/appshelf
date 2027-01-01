package io.github.xtratter.appshelf

import io.github.xtratter.uikit.Haptics
import io.github.xtratter.uikit.Help
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Editing an opened saved list: tick apps in or out, then write it back where it came from or to a new file.
 * The edited list lives in [MainActivity.restore]; until it is written, [MainActivity.restoreDirty] is set.
 */
object ListEditDialog {
    /** Buttons for the summary of an opened list: «Edit list» and, while there are unsaved edits, «Save changes…». */
    fun row(a: MainActivity): View = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        if (a.restoreDirty) addView(TextView(a).apply {
            setText(R.string.ed_unsaved); textSize = 13.5f; setTextColor(Ui.heroWarn); setPadding(0, a.dp(2f), 0, a.dp(8f))
        })
        addView(LinearLayout(a).apply {
            isBaselineAligned = false
            val edit = a.button(a.getString(R.string.ed_edit), false, Ui.onHero) { edit(a) }
            Help.attach(edit, R.string.ed_edit, R.string.h_edit)
            addView(edit, LinearLayout.LayoutParams(0, a.dp(Ui.buttonDp), 1f))
            if (a.restoreDirty) addView(a.button(a.getString(R.string.ed_save), true) { save(a) },
                LinearLayout.LayoutParams(0, a.dp(Ui.buttonDp), 1f).apply { leftMargin = a.dp(10f) })
        }, LinearLayout.LayoutParams(-1, -2))
    }

    /** Checklist: apps of the list are ticked, the other apps of this phone are not. */
    private fun edit(a: MainActivity) {
        val s = a.restore ?: return
        val installed = a.installed?.let { a.visible(it) } ?: return
        val listed = s.apps.mapTo(HashSet()) { it.pkg }
        val before = installed.map { it.pkg }.filterTo(HashSet()) { it !in listed }
        SelectDialog.show(a, ListEdit.candidates(a.visible(s.apps), installed), before, a.getString(R.string.ed_title), R.string.ed_count) { excluded ->
            if (excluded == before) return@show
            val edited = ListEdit.apply(s, installed, excluded, LinkStore.mine(a), TagStore.book(a).apps, a.restoreOpened, ReviewStore.book(a))
            // an empty list could not be opened again
            if (edited.apps.isEmpty()) {
                Haptics.play(Haptics.Kind.ERROR)
                Toast.makeText(a, R.string.ed_empty, Toast.LENGTH_LONG).show()
                return@show
            }
            a.applyEdit(edited)
            save(a)
        }
    }

    /** Where to save: back to the same place (if that makes sense) or to a new file. Cancelling keeps the edits. */
    fun save(a: MainActivity) {
        val s = a.restore ?: return
        val origin = a.restoreOrigin
        val autosaved = LocalBackup.target(a.prefs) == LocalBackup.Target.FILE && origin is ListOrigin.File && origin.uri == a.prefs.autosaveUri
        val warning = when {
            origin == null -> null
            autosaved -> R.string.ed_warn_autosave
            origin.format == null -> R.string.ed_warn_csv
            // the same file may have another address when picked through another provider
            origin is ListOrigin.File && origin.name == LocalBackup.rewrittenFileName(a, a.prefs) -> R.string.ed_warn_autosave_name
            origin is ListOrigin.File && LocalBackup.mayBePruned(a, a.prefs, origin.name) -> R.string.ed_warn_local_version
            origin is ListOrigin.File && LocalBackup.isOfOtherPhone(a, a.prefs, origin.name) -> R.string.ed_warn_other_phone
            origin is ListOrigin.Server && (origin.name == Sync.FILE || ListFile.isVersionOf(origin.name, Sync.FILE)) -> R.string.ed_warn_sent
            else -> null
        }
        val target = origin?.takeIf { it.format != null && !autosaved }
        val place = if (target is ListOrigin.Server) "WebDAV · " + target.path else target?.name
        val b = AlertDialog.Builder(a)
            .setTitle(R.string.ed_save_title)
            .setMessage(listOfNotNull(
                place?.let { a.getString(R.string.ed_save_same_text, it) },
                a.getString(R.string.ed_save_count, a.visible(s.apps).size),
                warning?.let { a.getString(it) },
            ).joinToString("\n\n"))
            .setNegativeButton(R.string.cancel, null)
        if (target != null) b.setPositiveButton(R.string.sv_save) { _, _ -> write(a, s, target) }
            .setNeutralButton(R.string.ed_save_new) { _, _ -> pickCopy(a) }
        else b.setPositiveButton(R.string.ed_save_new) { _, _ -> pickCopy(a) }
        b.show().also { Ui.glassDialog(it) }
    }

    /** The list has unsaved edits and is about to be closed: save them, or discard and go on with [then]. */
    fun leave(a: MainActivity, then: () -> Unit) {
        AlertDialog.Builder(a)
            .setTitle(R.string.ed_unsaved)
            .setMessage(R.string.ed_leave_text)
            .setPositiveButton(R.string.ed_save) { _, _ -> save(a) }
            .setNeutralButton(R.string.ed_discard) { _, _ -> then() }
            .setNegativeButton(R.string.cancel, null)
            .show().also { Ui.glassDialog(it) }
    }

    /** A copy is always JSON: the only format that keeps everything. */
    private fun pickCopy(a: MainActivity) = a.pick(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = Format.JSON.mime
        putExtra(Intent.EXTRA_TITLE, ListEdit.copyName(a.restoreOrigin))
    }, MainActivity.REQ_EDIT_SAVE)

    /** The place for a copy is chosen; from now on the opened list is that file. */
    fun saveCopy(a: MainActivity, uri: Uri) {
        val s = a.restore ?: return
        write(a, s, ListOrigin.File(uri.toString(), a.fileName(uri), Format.JSON))
    }

    private fun write(a: MainActivity, s: Snapshot, to: ListOrigin) {
        val format = to.format ?: return
        val job = Runnable {
            val err = try {
                // a list read from CSV has no date
                val dated = if (s.created > 0) s else s.copy(created = System.currentTimeMillis())
                // everything is ready before the file is opened: opening truncates it
                val data = ListFile.write(dated, format, a::sourceName).toByteArray()
                when (to) {
                    is ListOrigin.File -> {
                        a.contentResolver.openOutputStream(Uri.parse(to.uri), "wt")!!.use { it.write(data) }
                        LocalBackup.changedByHand(a, a.prefs, to.name)
                    }
                    is ListOrigin.Server -> Sync.dav(Prefs(a)).put(to.path, data, format.mime)
                }
                null
            } catch (e: Exception) {
                e
            }
            a.runOnUiThread {
                val host = liveHost(a) ?: return@runOnUiThread
                if (err == null) host.editSaved(s, to)
                Haptics.play(if (err == null) Haptics.Kind.SUCCESS else Haptics.Kind.ERROR)
                Toast.makeText(host, if (err == null) host.getString(R.string.saved_to, to.name)
                    else host.getString(R.string.save_failed, if (to is ListOrigin.Server) Sync.error(host, err) else err.message),
                    Toast.LENGTH_LONG).show()
            }
        }
        if (to is ListOrigin.Server) {
            Toast.makeText(a, R.string.dav_connecting, Toast.LENGTH_SHORT).show()
            Thread(job).start()
        } else a.io.execute(job)
    }
}
