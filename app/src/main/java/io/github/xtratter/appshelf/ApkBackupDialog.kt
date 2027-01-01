package io.github.xtratter.appshelf

import io.github.xtratter.uikit.Haptics
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.atomic.AtomicBoolean

/** «Копии APK»: куда (WebDAV или папка), что (из APK-файлов или все), обновлять ли при отправке; «Сделать копию сейчас». */
object ApkBackupDialog {
    fun show(a: MainActivity) {
        val p = Prefs(a)
        val dp = a.resources.displayMetrics.density
        fun px(v: Float) = (v * dp).toInt()
        val tint = ColorStateList.valueOf(Ui.primary)
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(22f), px(22f), px(22f), px(8f))
        }
        fun label(text: String, size: Float = 13.5f, color: Int = Ui.TEXT2, top: Float = 0f) = TextView(a).apply {
            this.text = text; textSize = size; setTextColor(color); setLineSpacing(0f, 1.1f); setPadding(0, px(top), 0, px(4f))
        }
        fun header(text: Int) = box.addView(label(a.getString(text), 15f, Ui.primary, 12f).apply { typeface = Ui.medium })
        fun radio(text: String, checked: Boolean, enabled: Boolean = true, click: () -> Unit) = RadioButton(a).apply {
            id = View.generateViewId(); this.text = text; textSize = 15f
            setTextColor(if (enabled) Ui.TEXT else Ui.TEXT3); buttonTintList = tint
            minHeight = px(44f); isChecked = checked; isEnabled = enabled
            setOnClickListener { click() }
        }

        box.addView(TextView(a).apply { setText(R.string.bk_title); textSize = 20f; typeface = Ui.medium; setTextColor(Ui.TEXT) })
        box.addView(label(a.getString(R.string.bk_explain), top = 4f))

        val dialog = AlertDialog.Builder(a).setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton(R.string.bk_now, null)
            .setNegativeButton(R.string.close, null)
            .create()

        // куда
        header(R.string.bk_where)
        val where = RadioGroup(a)
        val davOk = p.davUrl.isNotEmpty()
        where.addView(radio(a.getString(R.string.bk_webdav) + if (davOk) "" else " — " + a.getString(R.string.bk_webdav_off),
            p.apkDest == ApkBackup.Dest.WEBDAV.name && davOk, davOk) { p.apkDest = ApkBackup.Dest.WEBDAV.name; a.backupsChanged() })
        val folderName = p.apkFolderUri.takeIf { it.isNotEmpty() }?.let { Uri.parse(it).lastPathSegment?.substringAfterLast(':') }
        where.addView(radio(a.getString(R.string.bk_folder) + (folderName?.let { " — $it" } ?: ""),
            p.apkDest == ApkBackup.Dest.FOLDER.name && p.apkFolderUri.isNotEmpty()) {
            if (p.apkFolderUri.isEmpty()) { dialog.dismiss(); a.pickApkFolder() } else { p.apkDest = ApkBackup.Dest.FOLDER.name; a.backupsChanged() }
        })
        box.addView(where)
        box.addView(label(a.getString(R.string.bk_folder_other), 13f, Ui.primary).apply {
            setOnClickListener { dialog.dismiss(); a.pickApkFolder() }
        })

        // что
        header(R.string.bk_what)
        val what = RadioGroup(a)
        val counts = label("", 12.5f, Ui.TEXT3)
        what.addView(radio(a.getString(R.string.bk_scope_apk), p.apkScope == ApkBackup.Scope.APK_ONLY.name) {
            p.apkScope = ApkBackup.Scope.APK_ONLY.name })
        what.addView(radio(a.getString(R.string.bk_scope_all), p.apkScope == ApkBackup.Scope.ALL.name) {
            p.apkScope = ApkBackup.Scope.ALL.name })
        box.addView(what)
        box.addView(counts)

        box.addView(CheckBox(a).apply {
            setText(R.string.bk_auto); textSize = 15f; setTextColor(Ui.TEXT); buttonTintList = tint
            isChecked = p.apkAuto; minHeight = px(44f)
            setOnCheckedChangeListener { _, on -> p.apkAuto = on }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(8f) })
        val status = label("", 13.5f, Ui.TEXT2, 8f)
        box.addView(status)

        dialog.show()
        Ui.glassDialog(dialog)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (ApkBackup.dest(p) == null) { status.setTextColor(Ui.WARN); status.setText(R.string.bk_no_dest); return@setOnClickListener }
            dialog.dismiss()
            runNow(a)
        }
        // сколько приложений и сколько копий уже есть — считаем в фоне
        Thread {
            val apk = ApkBackup.targets(a, ApkBackup.Scope.APK_ONLY).size
            val all = ApkBackup.targets(a, ApkBackup.Scope.ALL).size
            val have = runCatching { ApkBackup.index(a).size }.getOrNull()
            a.ui {
                counts.text = a.getString(R.string.bk_counts, apk, all)
                status.text = if (have == null) "" else a.resources.getQuantityString(R.plurals.bk_have, have, have)
            }
        }.start()
    }

    // ---------- the run ----------

    /** Copies being made; belongs to this object, not to a screen, so that it survives rotation (see [attach]). */
    private class Job {
        val stop = AtomicBoolean(false)
        var done = 0
        var total = 0
        var label = ""
    }

    // all of this only on the main thread
    private var job: Job? = null
    private var window: AlertDialog? = null
    private var host: MainActivity? = null
    private var bar: ProgressBar? = null
    private var info: TextView? = null
    /** The run ended while there was no screen: its result is shown on the next one. */
    private var unseen: ApkBackup.Result? = null
    private val main = Handler(Looper.getMainLooper())

    /** Make the copies now, with a progress window («3 of 24 — Telegram») and «Stop»; [only] — just these apps (a selection). */
    fun runNow(a: MainActivity, only: Set<String>? = null) {
        if (job != null) return attach(a)
        val j = Job()
        job = j
        showProgress(a, j)
        val app = a.applicationContext
        Thread {
            val r = try {
                val scope = runCatching { ApkBackup.Scope.valueOf(Prefs(app).apkScope) }.getOrDefault(ApkBackup.Scope.APK_ONLY)
                ApkBackup.run(app, ApkBackup.targets(app, scope, only), j.stop, partial = only != null, abort = true) { i, n, label ->
                    main.post { j.done = i; j.total = n; j.label = label; if (job === j) update(j) }
                }
            } catch (e: Exception) {
                ApkBackup.Result(0, 0, 0, Sync.error(app, e))
            }
            main.post {
                if (job === j) { job = null; close() }
                val h = MainActivity.current?.get()?.takeIf { !it.isDestroyed }
                if (h != null) report(h, r) else unseen = r
            }
        }.start()
    }

    /** The screen is shown, maybe a new one after rotation: the progress window or a result nobody has seen goes there. */
    fun attach(a: MainActivity) {
        unseen?.let { unseen = null; report(a, it) }
        val j = job ?: return
        if (host !== a || window?.isShowing != true) { close(); showProgress(a, j) }
    }

    /** The screen [a] is closing: its window closes with it, the run goes on. */
    fun detach(a: MainActivity) { if (host === a) close() }

    private fun close() {
        runCatching { window?.dismiss() }
        window = null; host = null; bar = null; info = null
    }

    private fun showProgress(a: MainActivity, j: Job) {
        val keepOpen = TextView(a).apply { setText(R.string.bk_keep_open); textSize = 12.5f; setTextColor(Ui.TEXT3) }
        val b = progressBar(a)
        val t = progressInfo(a)
        host = a; bar = b; info = t
        window = progressDialog(a, a.getString(R.string.bk_title), progressBox(a, b to 0, t to 6, keepOpen to 8), R.string.q_stop) {
            j.stop.set(true)
            if (job === j) { job = null; close() }
        }.also { it.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        if (j.total > 0) update(j)
    }

    private fun update(j: Job) {
        bar?.apply { isIndeterminate = false; max = j.total; progress = j.done }
        info?.apply { text = context.getString(R.string.bk_progress, j.done, j.total, j.label) }
    }

    private fun report(a: MainActivity, r: ApkBackup.Result) {
        Haptics.play(if (r.failed == 0 && r.error == null) Haptics.Kind.SUCCESS else Haptics.Kind.ERROR)
        val msg = r.error?.takeIf { r.saved + r.skipped == 0 } ?: a.getString(R.string.bk_done, r.saved, r.skipped, r.failed)
        Toast.makeText(a, msg, Toast.LENGTH_LONG).show()
        a.refreshBackups()
    }
}
