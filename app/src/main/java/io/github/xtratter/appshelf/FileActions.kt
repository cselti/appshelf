package io.github.xtratter.appshelf

import io.github.xtratter.uikit.Haptics
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast

/** Open a system file picker; if the phone has none (the Files app is disabled), say so instead of crashing. */
internal fun MainActivity.pick(intent: Intent, requestCode: Int) {
    try {
        startActivityForResult(intent, requestCode)
    } catch (e: ActivityNotFoundException) {
        Haptics.play(Haptics.Kind.ERROR)
        Toast.makeText(this, R.string.no_picker, Toast.LENGTH_LONG).show()
        pickCancelled(requestCode)
    }
}

/** Nothing was picked: the local backup window, closed for the picker, comes back with what was set in it. */
internal fun MainActivity.pickCancelled(requestCode: Int) {
    if (requestCode != MainActivity.REQ_AUTOSAVE && requestCode != MainActivity.REQ_LOCAL_FOLDER) return
    val draft = localBackupDraft ?: return
    localBackupDraft = null
    LocalBackupDialog.show(this, draft)
}

internal fun MainActivity.sourceName(s: Source) = getString(s.title)

/** «Save selected apps (5)» or, for the apps of a [tag], «Save “Games” (5)». */
internal fun MainActivity.selectionTitle(count: Int, tag: String?): String =
    if (tag == null) getString(R.string.sel_save_title, count) else getString(R.string.tg_save_title, tag, count)

/** Save the whole list in the format [f]: the place is chosen in the system picker. */
internal fun MainActivity.saveList(f: Format) {
    if (installed != null) pickSavePlace(f, null, null)
}

/** Save the apps [only], a selection, maybe of a [tag], to a file: choose the format, then the place in the system picker. */
internal fun MainActivity.saveToFile(only: Set<String>, tag: String? = null) {
    val formats = Format.entries
    if (installed == null) return
    val names = arrayOf(getString(R.string.fmt_json), getString(R.string.fmt_md), getString(R.string.fmt_csv))
    AlertDialog.Builder(this)
        .setTitle(selectionTitle(only.size, tag))
        .setItems(names) { _, i ->
            pickSavePlace(formats[i], only, tag)
        }
        .setNegativeButton(R.string.cancel, null)
        .show().also { Ui.glassDialog(it) }
}

/** What is being saved is remembered here: the selection on the screen may change before the picker returns. */
private fun MainActivity.pickSavePlace(f: Format, only: Set<String>?, tag: String?) {
    pendingFormat = f
    pendingOnly = only
    pendingTag = tag
    // the regular list may be made by some tags: then they are in the name too
    val names = if (only != null) tag else SaveChoice.tags(this).joinToString("-")
    pick(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = f.mime
        putExtra(Intent.EXTRA_TITLE, ListFile.fileName(System.currentTimeMillis(), f, selection = only != null, tag = names))
    }, if (only != null) MainActivity.REQ_SAVE_SELECTED else MainActivity.REQ_SAVE)
}

/** Свои ссылки в формате каталога (sources.json) — чтобы перенести их в репозиторий каталога. */


/** Сохранить настройки в файл на телефоне (системный выбор места). */
internal fun MainActivity.saveSettingsFile(passphrase: String?) {
    settingsPassphrase = passphrase
    settingsWithPass = passphrase != null
    pick(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = "application/json"
        putExtra(Intent.EXTRA_TITLE, FolderFiles.settingsName(LocalBackup.phoneName(LocalBackup.device(this@saveSettingsFile, prefs))))
    }, MainActivity.REQ_SETTINGS_SAVE)
}

internal fun MainActivity.openSettingsFile() {
    pick(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = "*/*"
    }, MainActivity.REQ_SETTINGS_OPEN)
}

/** Применить настройки из текста: всё сразу на экране, расписание WebDAV — заново. */
internal fun MainActivity.importSettings(text: String) {
    // пароль в файле зашифрован — сначала спросим фразу, настройки при неверной фразе не меняются
    if (SettingsIO.needsPassphrase(text)) PassphraseDialog.ask(this) { applySettings(text, it) } else applySettings(text, null)
}

private fun MainActivity.applySettings(text: String, passphrase: String?) {
    var done: SettingsIO.Applied? = null
    val limitChanged = try { SaveChoice.changedBy(this) { done = SettingsIO.apply(this, text, passphrase) } } catch (e: Passphrase.Wrong) {
        Haptics.play(Haptics.Kind.ERROR)
        Toast.makeText(this, R.string.st_wrong_phrase, Toast.LENGTH_LONG).show()
        importSettings(text)   // спросить ещё раз
        return
    } catch (e: Exception) {
        Haptics.play(Haptics.Kind.ERROR)
        Toast.makeText(this, R.string.st_bad_file, Toast.LENGTH_LONG).show(); return
    }
    Kit.init(this)
    Sync.schedule(this)
    LocalBackup.schedule(this)
    applyThemeInPlace {}
    val tagsOk = done?.tags != false
    Haptics.play(if (tagsOk) Haptics.Kind.SUCCESS else Haptics.Kind.ERROR)
    Toast.makeText(this, if (!tagsOk) R.string.st_restored_no_tags else if (done?.pass == true) R.string.st_restored_pass
        else if (done?.forgotten == true) R.string.st_restored_login else R.string.st_restored,
        Toast.LENGTH_LONG).show()
    if (limitChanged) SaveChoice.tell(this)
}

/** The file is meant to be published: if it also tells what kind some apps are, taken from the user's tags, say so first. */
internal fun MainActivity.exportLinks() {
    val kinds = LinkStore.exportedKinds(this).size
    if (kinds == 0) return pickLinksFile()
    AlertDialog.Builder(this).setTitle(R.string.links_export)
        .setMessage(getString(R.string.links_export_text, LinkStore.exported(this).size, kinds))
        .setPositiveButton(R.string.dav_save) { _, _ -> pickLinksFile() }
        .setNegativeButton(R.string.cancel, null)
        .show().also { Ui.glassDialog(it) }
}

private fun MainActivity.pickLinksFile() {
    pick(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = Format.JSON.mime
        putExtra(Intent.EXTRA_TITLE, "sources.json")
    }, MainActivity.REQ_LINKS)
}

internal fun MainActivity.share() {
    val s = snapshot() ?: return
    val text = ListFile.write(s, Format.MARKDOWN, ::sourceName)
    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, "AppShelf — " + ListFile.date(s.created))
        putExtra(Intent.EXTRA_TEXT, text)
    }, getString(R.string.share_list)))
}

/** Share the selected apps as text, with the marks of favourites, ratings, links and notes. */
internal fun MainActivity.shareSelected() {
    val apps = ListFile.sorted(selectedApps())
    if (apps.isEmpty()) return
    val reviews = ReviewStore.book(this)
    val text = apps.joinToString("\n") { a ->
        listOf("• " + (if (reviews.favorite(a.pkg)) Reviews.HEART else "") + a.label, a.pkg, sourceText(a), reviews.rate(a.pkg).let { if (it > 0) Reviews.text(it) else "" },
            LinkStore.get(this, a.pkg).joinToString(" ") { it.url }, reviews.note(a.pkg)).filter { it.isNotEmpty() }.joinToString(" — ")
    }
    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }, getString(R.string.share_list)))
}

/**
 * Write the list to [uri] in the background and report the result.
 * [only] — just these apps; such a file does not count as a save of the whole list, and it replaces a local backup
 * only after the user agrees ([sure]).
 */
private fun MainActivity.writeTo(uri: Uri, f: Format, only: Set<String>?, tag: String? = null, sure: Boolean = false) {
    // taken now: later changes to the list must not get into the file. Null if the screen was recreated behind the picker
    val ready = installed?.let { Apps.snapshot(this, it, prefs, only) }
    io.execute {
        if (only != null && !sure && LocalBackup.isOwnFile(this, prefs, uri)) {
            val name = fileName(uri)
            runOnUiThread { liveHost(this)?.askOverBackup(uri, name, f, only, tag) }
            return@execute
        }
        var created = 0L
        val err = try {
            val s = ready ?: Apps.snapshot(this, Apps.load(this, reuse = true), prefs, only)
            // an empty list could not be opened again
            check(only == null || s.apps.isNotEmpty()) { getString(R.string.ed_empty) }
            created = s.created
            // ready before the file is opened: opening truncates it
            val data = ListFile.write(s, f, ::sourceName).toByteArray()
            contentResolver.openOutputStream(uri, "wt")!!.use { it.write(data) }
            if (only != null) LocalBackup.changedByHand(this, prefs, fileName(uri))
            null
        } catch (e: Exception) {
            e
        }
        main.post {
            // Markdown is only for reading: it cannot be opened again, so it must not look like a backup
            if (err == null && only == null && f != Format.MARKDOWN) {
                prefs.lastSaved = created
                prefs.lastSavedName = fileName(uri)
                liveHost(this)?.refreshSummary()
            }
            Haptics.play(if (err == null) Haptics.Kind.SUCCESS else Haptics.Kind.ERROR)
            Toast.makeText(this, if (err == null) getString(R.string.saved_to, fileName(uri))
            else getString(R.string.save_failed, err.message), Toast.LENGTH_LONG).show()
        }
    }
}

/** The place chosen for a selection is a file of the local backup: a few apps there would replace the whole list. */
private fun MainActivity.askOverBackup(uri: Uri, name: String, f: Format, only: Set<String>, tag: String?) {
    AlertDialog.Builder(this)
        .setTitle(selectionTitle(only.size, tag))
        .setMessage(getString(R.string.sel_over_backup, name))
        .setPositiveButton(R.string.sel_other_file) { _, _ -> pickSavePlace(f, only, tag) }
        .setNeutralButton(R.string.sel_save_anyway) { _, _ -> writeTo(uri, f, only, tag, sure = true) }
        .setNegativeButton(R.string.cancel, null)
        .show().also { Ui.glassDialog(it) }
}

internal fun MainActivity.fileName(uri: Uri): String = try {
    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    } ?: uri.lastPathSegment.orEmpty()
} catch (e: Exception) {
    uri.lastPathSegment.orEmpty()
}

/**
 * On-launch local backup: writes the list if enabled and a local target is configured. Not while a list is being restored: the phone has only
 * some of its apps then. It is made up for when the list or the page «Restore» is closed.
 */
internal fun MainActivity.localBackupOnLaunch() {
    if (!prefs.localOnLaunch || LocalBackup.target(prefs) == null) return
    if (isDestroyed || restore != null || SaveDialog.restoring(this)) return
    val apps = installed ?: return
    val app = applicationContext
    io.execute {
        val older = LocalBackup.run(app, onLaunch = true, apps = apps).older ?: return@execute
        // once while AppShelf is running; the status line goes on telling
        main.post { if (!olderAsked) liveHost(this)?.let { olderAsked = true; it.askOlder(older, null) } }
    }
}

private var olderAsked = false

/**
 * The single file of the local backup has the list [older], with apps that this phone lacks, maybe from before it was reset: restore it, replace it, or use
 * another file? [once] — see [LocalBackup.run]; [leave] closes the window that has asked.
 */
internal fun MainActivity.askOlder(older: Snapshot, once: LocalBackup.Dest?, leave: () -> Unit = {}) {
    val uri = once?.uri ?: prefs.autosaveUri
    AlertDialog.Builder(this).setTitle(R.string.lb_older_title)
        .setMessage(getString(R.string.lb_older_text, older.apps.size, ListFile.date(older.created)))
        .setPositiveButton(R.string.lb_older_restore) { _, _ -> leave(); showSnapshot(older, ListOrigin.File(uri, LocalBackup.FILE, Format.JSON)) }
        .setNeutralButton(R.string.lb_older_replace) { _, _ ->
            val app = applicationContext
            Thread {
                val r = LocalBackup.run(app, once = once, sure = true)
                main.post {
                    val h = liveHost(this) ?: return@post
                    Haptics.play(if (r.ok) Haptics.Kind.SUCCESS else Haptics.Kind.ERROR)
                    Toast.makeText(h, h.getString(if (r.ok) R.string.saved_to else R.string.save_failed, r.message), Toast.LENGTH_LONG).show()
                    h.refreshSummary()
                }
            }.start()
        }
        .setNegativeButton(R.string.lb_file_other) { _, _ -> leave(); LocalBackupDialog.show(this) }
        .show().also { Ui.glassDialog(it) }
}

internal fun MainActivity.pickLocalFolder() {
    pick(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), MainActivity.REQ_LOCAL_FOLDER)
}

internal fun MainActivity.pickLocalFile() {
    pick(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = Format.JSON.mime
        putExtra(Intent.EXTRA_TITLE, LocalBackup.FILE)
    }, MainActivity.REQ_AUTOSAVE)
}

internal fun MainActivity.openList() {
    pick(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = "*/*"
        putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/csv", "text/comma-separated-values",
            "text/plain", "application/octet-stream"))
    }, MainActivity.REQ_OPEN)
}

/**
 * Write the settings to [uri]. The passphrase is kept only in memory: if the screen was recreated while the picker was
 * open, it is [lost]. Then the file is written without the password, and the phrase is asked again to add it.
 */
private fun MainActivity.writeSettings(uri: Uri, passphrase: String?, lost: Boolean = false) {
    io.execute {
        val err = try {
            val data = SettingsIO.write(this, passphrase).toByteArray()
            contentResolver.openOutputStream(uri, "wt")!!.use { it.write(data) }
            null
        } catch (e: Exception) { e }
        main.post {
            if (err == null) prefs.settingsSaved = System.currentTimeMillis()
            val h = liveHost(this)
            if (err == null) h?.refreshSummary()   // the page «Save» says when
            if (err == null && lost && h != null) {
                PassphraseDialog.askNew(h, R.string.st_phrase_again_text) { h.writeSettings(uri, it) }
                return@post
            }
            Haptics.play(if (err == null) Haptics.Kind.SUCCESS else Haptics.Kind.ERROR)
            Toast.makeText(this, if (err == null) getString(R.string.saved_to, fileName(uri))
            else getString(R.string.save_failed, err.message), Toast.LENGTH_LONG).show()
        }
    }
}

/** Результат системного выбора файла ([MainActivity.onActivityResult]); [uri] уже проверен. */
internal fun MainActivity.handleFileResult(requestCode: Int, uri: Uri) {
    when (requestCode) {
        MainActivity.REQ_SAVE -> writeTo(uri, pendingFormat, only = null)
        MainActivity.REQ_SAVE_SELECTED -> writeTo(uri, pendingFormat, only = pendingOnly.orEmpty(), tag = pendingTag)
        MainActivity.REQ_AUTOSAVE -> LocalBackupDialog.picked(this, LocalBackup.Target.FILE, uri)
        MainActivity.REQ_LOCAL_FOLDER -> LocalBackupDialog.picked(this, LocalBackup.Target.FOLDER, uri)
        MainActivity.REQ_SETTINGS_SAVE -> {
            val phrase = settingsPassphrase
            val lost = settingsWithPass && phrase == null
            settingsPassphrase = null; settingsWithPass = false
            writeSettings(uri, phrase, lost)
        }
        MainActivity.REQ_SETTINGS_OPEN -> io.execute {
            val text = try { contentResolver.openInputStream(uri)!!.use { it.readLimited().toString(Charsets.UTF_8) } } catch (e: Exception) { "" }
            main.post { if (!isDestroyed) importSettings(text) }
        }
        MainActivity.REQ_APK_FOLDER -> {
            try {
                contentResolver.takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            } catch (e: SecurityException) {}
            prefs.apkFolderUri = uri.toString()
            prefs.apkDest = ApkBackup.Dest.FOLDER.name
            backupsChanged()
            ApkBackupDialog.show(this)
        }
        MainActivity.REQ_EDIT_SAVE -> ListEditDialog.saveCopy(this, uri)
        MainActivity.REQ_LINKS -> io.execute {
            val err = try {
                contentResolver.openOutputStream(uri, "wt")!!.use { it.write(LinkStore.catalogExport(this).toByteArray()) }
                null
            } catch (e: Exception) {
                e
            }
            main.post {
                Toast.makeText(this, if (err == null) getString(R.string.saved_to, fileName(uri))
                else getString(R.string.save_failed, err.message), Toast.LENGTH_LONG).show()
            }
        }
        MainActivity.REQ_OPEN -> io.execute {
            val result = try {
                val text = (contentResolver.openInputStream(uri) ?: throw java.io.IOException(getString(R.string.lb_e_read))).use { it.readLimited().toString(Charsets.UTF_8) }
                readList(text) to ListOrigin.File(uri.toString(), fileName(uri), ListFile.ownFormat(text))
            } catch (e: Exception) {
                main.post { Toast.makeText(this, LocalBackup.error(this, e, LocalBackup.isElsewhere(uri.authority)), Toast.LENGTH_LONG).show() }
                return@execute
            }
            main.post {
                showSnapshot(result.first, result.second)
            }
        }
    }
}
