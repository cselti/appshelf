package io.github.xtratter.appshelf

import io.github.xtratter.uikit.Haptics
import io.github.xtratter.uikit.Help
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Local backup settings: SAF folder (with 1–50 version rotation) or single SAF file (overwritten in-place),
 * on-launch autosave toggle, offline schedule via [SchedulePicker], and immediate "Save now" action.
 */
object LocalBackupDialog {
    /** Unsaved dialog edits, including a just picked destination; nothing here is in effect until Save. */
    data class Draft(
        val target: LocalBackup.Target?,
        val fileUri: String,
        val folderUri: String,
        val keep: Int,
        val onLaunch: Boolean,
        val schedule: Schedule,
        val share: Boolean,
        val name: String,
    ) {
        fun toBundle() = Bundle().apply {
            putString("target", target?.name)
            putString("fileUri", fileUri)
            putString("folderUri", folderUri)
            putInt("keep", keep)
            putBoolean("onLaunch", onLaunch)
            putString("repeat", schedule.repeat.name)
            putInt("hour", schedule.hour)
            putInt("minute", schedule.minute)
            putInt("days", schedule.days)
            putInt("every", schedule.every)
            putLong("anchor", schedule.anchor)
            putBoolean("share", share)
            putString("name", name)
        }

        companion object {
            fun of(p: Prefs) = Draft(LocalBackup.target(p), p.autosaveUri, p.localFolderUri, p.localKeep, p.localOnLaunch, p.localSchedule(), p.localShare, p.localName)

            fun of(b: Bundle) = Draft(
                LocalBackup.Target.entries.firstOrNull { it.name == b.getString("target") },
                b.getString("fileUri").orEmpty(), b.getString("folderUri").orEmpty(), b.getInt("keep"), b.getBoolean("onLaunch"),
                Schedule(
                    Repeat.entries.firstOrNull { it.name == b.getString("repeat") } ?: Repeat.OFF,
                    b.getInt("hour"), b.getInt("minute"), b.getInt("days"), b.getInt("every"), b.getLong("anchor"),
                ), b.getBoolean("share"), b.getString("name").orEmpty(),
            )
        }
    }

    /** The system picker returned [uri]: keep access to it and reopen the dialog; it is stored only on Save. */
    fun picked(a: MainActivity, target: LocalBackup.Target, uri: Uri) {
        try {
            a.contentResolver.takePersistableUriPermission(uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        } catch (_: SecurityException) {
            // Provider refused persistable grant; warn below
        }
        if (!LocalBackup.hasPersistedWritePermission(a, uri)) Toast.makeText(a, R.string.lb_no_persist, Toast.LENGTH_LONG).show()
        val p = Prefs(a)
        val old = a.localBackupDraft ?: Draft.of(p)
        a.localBackupDraft = null
        val picked = uri.toString()
        val replaced = if (target == LocalBackup.Target.FILE) old.fileUri else old.folderUri
        if (replaced != picked) LocalBackup.releaseUriIfUnused(a, p, replaced)
        show(a, if (target == LocalBackup.Target.FILE) old.copy(target = target, fileUri = picked) else old.copy(target = target, folderUri = picked))
    }

    fun show(a: MainActivity, draft: Draft? = null) {
        val p = Prefs(a)
        val init = draft ?: Draft.of(p)
        val fileUri = init.fileUri
        val folderUri = init.folderUri
        val whenFmt = SimpleDateFormat("EEE, d MMM, HH:mm", Locale.getDefault())
        var busy = false
        val kit = DialogKit(a) { busy }
        val savedSched = p.localSchedule()
        val plan = SchedulePicker(
            kit = kit,
            initial = init.schedule,
            whenFmt = whenFmt,
            offText = R.string.lb_sched_off,
            showWifi = false,
            showNotify = false,
            saved = savedSched,
        )
        var target = init.target
        var keep = init.keep
        fun chosen() = target?.let { LocalBackup.Dest(it, if (it == LocalBackup.Target.FILE) fileUri else folderUri, keep) }
        val tint = ColorStateList.valueOf(Ui.primary)

        with(kit) {
            val box = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(px(22f), px(22f), px(22f), px(8f))
            }
            box.addView(TextView(a).apply {
                setText(R.string.lb_title); textSize = 20f; typeface = Ui.medium; setTextColor(Ui.TEXT)
            })
            box.addView(label(a.getString(R.string.lb_explain), top = 4f))

            lateinit var onLaunch: CheckBox
            lateinit var share: CheckBox
            val name = field(R.string.lb_name, init.name, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS).apply { hint = Apps.shortName(a) }
            lateinit var dialog: AlertDialog
            fun saveDraft() {
                a.localBackupDraft = Draft(target, fileUri, folderUri, keep, onLaunch.isChecked, plan.sched, share.isChecked, name.text.toString())
            }

            // ---------- destination card ----------
            val dest = card()
            dest.addView(label(a.getString(R.string.lb_where), 14f, Ui.primary).apply { typeface = Ui.medium })

            val where = RadioGroup(a)
            val rbFolder = RadioButton(a).apply {
                id = View.generateViewId()
                setText(R.string.lb_folder)
                textSize = 15f; setTextColor(Ui.TEXT); buttonTintList = tint; minHeight = px(44f)
                isChecked = target == LocalBackup.Target.FOLDER
            }
            val rbFile = RadioButton(a).apply {
                id = View.generateViewId()
                setText(R.string.lb_file)
                textSize = 15f; setTextColor(Ui.TEXT); buttonTintList = tint; minHeight = px(44f)
                isChecked = target == LocalBackup.Target.FILE
            }
            where.addView(rbFolder)
            where.addView(rbFile)
            dest.addView(where)
            // Names come from the storage provider, which may be slow (a cloud drive)
            Thread {
                val folder = if (folderUri.isEmpty()) "" else LocalBackup.folderDisplayName(a, Uri.parse(folderUri))
                val file = if (fileUri.isEmpty()) "" else LocalBackup.displayName(a, Uri.parse(fileUri))
                a.ui {
                    if (folder.isNotEmpty()) rbFolder.text = a.getString(R.string.lb_folder) + " — " + folder
                    if (file.isNotEmpty()) rbFile.text = a.getString(R.string.lb_file) + " — " + file
                }
            }.start()

            val pickLink = label("", 13.5f, Ui.primary, 2f).apply {
                minHeight = px(36f)
                gravity = Gravity.CENTER_VERTICAL
            }
            dest.addView(pickLink)

            // Version retention stepper and sharing (visible only in Folder mode)
            val keepBox = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
            val keepRow = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, px(8f), 0, 0) }
            val keepText = TextView(a).apply { textSize = 15f; setTextColor(Ui.TEXT) }
            val keepHint = label("", 12f, Ui.TEXT3, 4f)
            fun showKeep() {
                keepText.text = a.getString(R.string.dav_keep, keep)
                keepHint.text = if (keep <= 1) a.getString(R.string.lb_keep_one, LocalBackup.baseName(ListFile.safeName(name.text.toString()).ifEmpty { Apps.shortName(a) }))
                    else a.getString(R.string.lb_keep_many)
            }
            fun stepKeep(d: Int) {
                val steps = intArrayOf(1, 2, 3, 5, 7, 10, 15, 20, 30, 50)
                val i = steps.indexOfFirst { it >= keep }.let { if (it < 0) steps.size - 1 else it }
                keep = steps[(i + d).coerceIn(0, steps.size - 1)]
                showKeep()
            }
            keepRow.addView(keepText, LinearLayout.LayoutParams(0, -2, 1f))
            keepRow.addView(pill("−") { stepKeep(-1) }, LinearLayout.LayoutParams(px(52f), px(40f)))
            keepRow.addView(pill("+") { stepKeep(1) }, LinearLayout.LayoutParams(px(52f), px(40f)).apply { leftMargin = px(8f) })
            keepBox.addView(keepRow)
            keepBox.addView(keepHint)
            showKeep()
            // who is who among phones with the same folder
            keepBox.addView(label(a.getString(R.string.lb_name), 12f, Ui.TEXT3, 10f))
            keepBox.addView(name)
            name.setOnFocusChangeListener { _, _ -> showKeep() }
            // links.json in the folder: several phones have the same notes and so on
            share = CheckBox(a).apply {
                setText(R.string.lb_share); textSize = 15f; setTextColor(Ui.TEXT); buttonTintList = tint
                isChecked = init.share; minHeight = px(44f)
                Help.attach(this, R.string.lb_title, R.string.h_lb_share)
            }
            keepBox.addView(share, gap(6f))
            keepBox.addView(label(a.getString(R.string.lb_share_hint), 12f, Ui.TEXT3))
            dest.addView(keepBox)
            box.addView(dest, gap(12f))

            fun refreshDest() {
                keepBox.visibility = if (target == LocalBackup.Target.FOLDER) View.VISIBLE else View.GONE
                when (target) {
                    LocalBackup.Target.FOLDER -> {
                        pickLink.visibility = View.VISIBLE
                        pickLink.setText(if (folderUri.isEmpty()) R.string.lb_folder_pick else R.string.lb_folder_other)
                        pickLink.setOnClickListener {
                            if (busy) return@setOnClickListener
                            saveDraft(); dialog.dismiss(); a.pickLocalFolder()
                        }
                    }
                    LocalBackup.Target.FILE -> {
                        pickLink.visibility = View.VISIBLE
                        pickLink.setText(if (fileUri.isEmpty()) R.string.lb_file_pick else R.string.lb_file_other)
                        pickLink.setOnClickListener {
                            if (busy) return@setOnClickListener
                            saveDraft(); dialog.dismiss(); a.pickLocalFile()
                        }
                    }
                    null -> pickLink.visibility = View.GONE
                }
            }

            val status = label("", 13.5f, Ui.TEXT2, 10f)
            fun showResult(ok: Boolean, at: Long, message: String) {
                status.setTextColor(if (ok) Ui.TEXT2 else Ui.WARN)
                status.text = a.getString(if (ok) R.string.lb_last_ok else R.string.lb_last_fail, whenFmt.format(Date(at)), message)
            }
            /** The stored status belongs to the saved destination only. */
            fun showLast() {
                if (p.localLast > 0 && chosen()?.samePlace(LocalBackup.dest(p)) == true) showResult(p.localOk, p.localLast, p.localMsg)
                else { status.setTextColor(Ui.TEXT2); status.setText(R.string.lb_never) }
            }
            showLast()

            rbFolder.setOnClickListener {
                if (busy) return@setOnClickListener
                if (folderUri.isEmpty()) {
                    saveDraft(); dialog.dismiss(); a.pickLocalFolder()
                } else {
                    target = LocalBackup.Target.FOLDER
                    refreshDest(); showLast()
                }
            }
            rbFile.setOnClickListener {
                if (busy) return@setOnClickListener
                if (fileUri.isEmpty()) {
                    saveDraft(); dialog.dismiss(); a.pickLocalFile()
                } else {
                    target = LocalBackup.Target.FILE
                    refreshDest(); showLast()
                }
            }

            // ---------- save now ----------
            box.addView(pill(a.getString(R.string.lb_save_now)) {
                val d = chosen()
                if (d == null) {
                    status.setTextColor(Ui.WARN); status.setText(R.string.lb_no_dest)
                    return@pill
                }
                busy = true
                // A radio button would switch on tap although the choice is ignored while saving
                rbFolder.isEnabled = false; rbFile.isEnabled = false
                status.setTextColor(Ui.TEXT2); status.setText(R.string.lb_saving)
                val app = a.applicationContext
                Thread {
                    val r = LocalBackup.run(app, once = d)
                    a.ui {
                        busy = false
                        if (!dialog.isShowing) return@ui
                        rbFolder.isEnabled = true; rbFile.isEnabled = true
                        showResult(r.ok, System.currentTimeMillis(), r.message)
                        if (r.ok) {
                            status.setTextColor(Ui.OK)
                            Haptics.play(Haptics.Kind.SUCCESS)
                        } else {
                            Haptics.play(Haptics.Kind.ERROR)
                        }
                        a.refreshSummary()
                        r.older?.let { a.askOlder(it, d) { dialog.dismiss() } }
                    }
                }.start()
            }, LinearLayout.LayoutParams(-1, px(44f)).apply { topMargin = px(12f) })
            box.addView(status)

            // ---------- schedule & on-launch ----------
            box.addView(label(a.getString(R.string.dav_schedule), 15f, Ui.primary, 14f).apply { typeface = Ui.medium })
            onLaunch = CheckBox(a).apply {
                setText(R.string.lb_on_launch); textSize = 15f; setTextColor(Ui.TEXT); buttonTintList = tint
                isChecked = init.onLaunch; minHeight = px(44f)
            }
            box.addView(onLaunch, gap(2f))
            box.addView(plan.view, gap(6f))

            val isConfigured = p.autosaveUri.isNotEmpty() || p.localFolderUri.isNotEmpty() ||
                p.localRepeat != Repeat.OFF.name || p.localOnLaunch
            val builder = AlertDialog.Builder(a)
                .setView(ScrollView(a).apply { addView(box) })
                .setPositiveButton(R.string.dav_save, null)
                .setNegativeButton(R.string.cancel, null)
            if (isConfigured) {
                builder.setNeutralButton(R.string.autosave_disable) { _, _ ->
                    LocalBackup.turnOff(a)
                    Haptics.play(Haptics.Kind.TICK)
                    a.refreshSummary()
                }
            }
            dialog = builder.create()
            refreshDest()
            dialog.show()
            Ui.glassDialog(dialog)
            // Closed without Save (Cancel, Turn off, rotation): give back access to a destination that was only picked here.
            // After Save it is in use, and while the picker is open the draft still holds it.
            // On the window itself: the styling moves the content into a wrapper, which also detaches it.
            dialog.window!!.decorView.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {}
                override fun onViewDetachedFromWindow(v: View) {
                    if (a.localBackupDraft != null) return
                    LocalBackup.releaseUriIfUnused(a, p, fileUri)
                    LocalBackup.releaseUriIfUnused(a, p, folderUri)
                }
            })

            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (busy) return@setOnClickListener
                val t = target
                val active = plan.sched.repeat != Repeat.OFF || onLaunch.isChecked
                if (active && t == null) {
                    status.setTextColor(Ui.WARN); status.setText(R.string.lb_no_dest)
                    return@setOnClickListener
                }
                if (plan.sched.repeat == Repeat.WEEKDAYS && plan.sched.days and Schedule.ALL == 0) {
                    status.setTextColor(Ui.WARN); status.setText(R.string.dav_no_days)
                    return@setOnClickListener
                }
                LocalBackup.saveDest(a, p, t, fileUri, folderUri, keep, share.isChecked, name.text.toString())
                p.localOnLaunch = onLaunch.isChecked
                p.setLocalSchedule(plan.forSaving())
                LocalBackup.schedule(a)
                if (onLaunch.isChecked && t != null && p.localLast == 0L) a.localBackupOnLaunch()
                if (p.localShare) a.refreshLinks()   // the other phones may already be there
                Haptics.play(Haptics.Kind.SUCCESS)
                dialog.dismiss()
                a.refreshSummary()
            }
        }
    }
}
