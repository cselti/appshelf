package io.github.xtratter.appshelf

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.FileNotFoundException
import java.io.IOException
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.TimeZone

/**
 * Offline local app-list backups to a SAF folder (with optional version rotation) or a single SAF file.
 * Runs on a schedule via [AlarmManager] + [SyncReceiver] + [SyncJob] (with [JobInfo.NETWORK_TYPE_NONE]),
 * and optionally on launch / exclusion changes.
 */
object LocalBackup {
    const val ACTION_RUN = "io.github.xtratter.appshelf.LOCAL_BACKUP"
    private const val ALARM_REQ = 1
    /** One-shot catch-up and transient-error retry job (offline, no network constraint). */
    const val JOB_ID = 4
    /** Periodic 3-hour watchdog that catches up missed alarms (offline, persisted across reboots). */
    const val WATCH_ID = 5
    private const val WATCH_EVERY = 3 * 60 * 60 * 1000L
    /** Suggested name for the single-file target; folder mode adds the phone's name, see [baseName]. */
    const val FILE = "AppShelf.json"
    /** On-launch saves closer together than this belong to one burst, see [inLaunchBurst]. */
    const val LAUNCH_BURST = 60 * 60 * 1000L

    enum class Target { FILE, FOLDER }

    /** Where and how to save: the picked SAF [uri] and, in folder mode, how many versions to [keep]. */
    data class Dest(val target: Target, val uri: String, val keep: Int) {
        fun samePlace(o: Dest?) = o != null && target == o.target && uri == o.uri
    }

    class Result(val ok: Boolean, val message: String, val retry: Boolean, val skipped: Boolean = false)

    // ---------- pure-JVM helpers (covered by LocalBackupTest) ----------

    /** Resolves active target; preserves legacy autosaveUri setups when [savedTarget] is empty. */
    fun resolveTarget(savedTarget: String, fileUri: String, folderUri: String): Target? = when {
        savedTarget == Target.FOLDER.name && folderUri.isNotEmpty() -> Target.FOLDER
        savedTarget == Target.FILE.name && fileUri.isNotEmpty() -> Target.FILE
        savedTarget.isEmpty() && fileUri.isNotEmpty() -> Target.FILE
        else -> null
    }

    /** Defaults on-launch saving to true for legacy autosaveUri upgrades when the key is not yet stored. */
    fun resolveOnLaunch(hasExplicitPref: Boolean, storedValue: Boolean, fileUri: String): Boolean =
        if (hasExplicitPref) storedValue else fileUri.isNotEmpty()

    /** What the phone [device] is called in the names of its files. */
    fun phoneName(device: String): String = device.take(60).trim()

    /** Folder-mode filename for this phone: phones sharing a folder must not overwrite or prune each other's lists. */
    fun baseName(device: String): String = "AppShelf-${phoneName(device)}.json"

    /** Safety copy that exists only while the single kept file [base] is being overwritten. No phone can have this name: [ListFile.safeName] leaves no parentheses. */
    fun safetyName(base: String): String = base.removeSuffix(".json") + " (new).json"

    /** Target filename inside a SAF folder: fixed [base] when keep <= 1, timestamped version otherwise. */
    fun targetFileName(base: String, keep: Int, createdMs: Long, tz: TimeZone = TimeZone.getDefault()): String =
        if (keep <= 1) base else ListFile.versionName(base, createdMs, tz)

    /**
     * Whether an on-launch save at [nowMs] continues a burst (uninstalling several apps, an install queue, toggling
     * exclusions). A burst keeps its first version and one latest version, so it cannot rotate out the history.
     */
    fun inLaunchBurst(lastMs: Long, nowMs: Long): Boolean = lastMs > 0 && nowMs - lastMs in 0 until LAUNCH_BURST

    /** Finds an existing SAF child's document ID by exact display name so keep <= 1 overwrites in-place. */
    fun findExistingDocId(children: List<Pair<String, String>>, displayName: String): String? =
        children.firstOrNull { it.second == displayName }?.first

    /**
     * Document IDs of older versions of [base] beyond [keep] that can be pruned. The just [written] document always
     * stays and takes one slot: after the clock moves back its name may sort as the oldest. The version called [spare] stays too,
     * without a slot: see [Prefs.localBefore].
     */
    fun filesToDelete(children: List<Pair<String, String>>, base: String, keep: Int, written: String, spare: String = ""): List<String> {
        if (keep <= 1) return emptyList()
        val others = children.filter { it.first != written && it.second != spare }
        val oldNames = ListFile.oldVersions(others.map { it.second }, base, keep - 1).toSet()
        return others.filter { it.second in oldNames }.map { it.first }
    }

    /** The lists of this phone in the folder that a save with [keep] versions may replace sooner or later, the newest first. */
    fun atRisk(children: List<Pair<String, String>>, base: String, keep: Int): List<Pair<String, String>> =
        children.filter { if (keep <= 1) it.second == base else ListFile.isVersionOf(it.second, base) }.sortedByDescending { it.second }

    /** Has the list [old] apps that [new] lacks? Then it may be what the phone had before it was reset, and the only place that knows them. */
    fun knowsMore(old: Snapshot, new: Snapshot): Boolean = new.apps.mapTo(HashSet()) { it.pkg }.let { have -> old.apps.any { it.pkg !in have } }

    /** Whether [name] is one of the dated versions of [base] that later saves delete. */
    fun mayBePruned(name: String, base: String, keep: Int): Boolean = keep > 1 && ListFile.isVersionOf(name, base)

    /** Deterministic SHA-256 of snapshot content (excluding timestamp) to avoid redundant on-launch versions. */
    fun contentFingerprint(s: Snapshot): String {
        val bytes = ListFile.write(s.copy(created = 0L), Format.JSON).toByteArray(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val hex = CharArray(digest.size * 2)
        val chars = "0123456789abcdef"
        for (i in digest.indices) {
            val b = digest[i].toInt() and 0xFF
            hex[i * 2] = chars[b ushr 4]
            hex[i * 2 + 1] = chars[b and 0x0F]
        }
        return String(hex)
    }

    /** Skips redundant on-launch saves only in versioned folder mode, when content is unchanged since a successful last run. */
    fun shouldSkipLaunchSave(target: Target, keep: Int, hash: String, lastHash: String, lastOk: Boolean): Boolean =
        lastOk && target == Target.FOLDER && keep > 1 && lastHash.isNotEmpty() && hash == lastHash

    /**
     * Retries only transient I/O errors; revoked permissions and missing targets require user action. If another app has the files
     * ([elsewhere]), «not found» may only mean that the phone is offline.
     */
    fun shouldRetry(e: Throwable, elsewhere: Boolean = false): Boolean =
        e is IOException && (elsewhere || e !is FileNotFoundException)

    /** [Prefs.localShareSince] of a failure that will not pass by itself. */
    const val LASTING = 1L

    /**
     * Since when sharing through the folder fails, after [e] at [now]; [since] is what was noted before. Without the permission or the folder itself
     * it is [LASTING]; an app that has the files [elsewhere] may only be offline, and a file may be away for a moment while it is replaced.
     */
    fun sharingFailed(e: Throwable, elsewhere: Boolean, since: Long, now: Long): Long = when {
        e is SecurityException || e is FileNotFoundException && !elsewhere -> LASTING
        since in LASTING + 1..now -> since
        else -> now
    }

    /** Is a failure of sharing since [since] worth telling the user [now]? What may pass by itself only after a day. */
    fun tellsSharing(since: Long, now: Long): Boolean = since == LASTING || since > 0 && now - since > 24 * 60 * 60 * 1000L

    /** Are the files of the storage provider [authority] not (only) on this phone? Those of Android itself are. */
    fun isElsewhere(authority: String?): Boolean = authority != null && !authority.startsWith("com.android.")

    /** Whether a scheduled backup was missed or is still pending catch-up. */
    fun isDueCatchUp(enabled: Boolean, nextMs: Long, pending: Boolean, nowMs: Long): Boolean =
        enabled && (pending || nextMs in 1..nowMs)

    /** Whether [Prefs.localPending] should remain set after a run finishes (only on retryable failures). */
    fun nextPendingAfterRun(wasPending: Boolean, ok: Boolean, retry: Boolean): Boolean =
        if (ok || !retry) false else wasPending

    /** Only the system storage provider puts a path into its document IDs; for others the ID means nothing to the user. */
    fun hasPathIds(authority: String?): Boolean = authority == "com.android.externalstorage.documents"

    /** Extracts a human-readable path from a SAF tree URI's lastPathSegment (e.g. "primary:Documents/AppShelf"). */
    fun formatFolderLabel(lastPathSegment: String?): String {
        val raw = lastPathSegment?.trim().orEmpty()
        if (raw.isEmpty()) return ""
        val idx = raw.lastIndexOf(':')
        if (idx < 0) return raw
        val after = raw.substring(idx + 1).trim('/')
        return after.ifEmpty { raw.substring(0, idx).trim('/') }
    }

    /** Checks whether [grants] (uriString to isWritePermission) includes a persisted write grant for [targetUri]. */
    fun hasPersistedWritePermission(grants: List<Pair<String, Boolean>>, targetUri: String): Boolean =
        targetUri.isNotEmpty() && grants.any { (uri, write) -> uri == targetUri && write }

    // ---------- Android SAF & background execution ----------

    fun target(p: Prefs): Target? = resolveTarget(p.localTarget, p.autosaveUri, p.localFolderUri)

    /** The saved destination; null when none is configured. */
    fun dest(p: Prefs): Dest? = target(p)?.let { Dest(it, if (it == Target.FILE) p.autosaveUri else p.localFolderUri, p.localKeep) }

    /**
     * Stores the destination confirmed in the dialog. A new place starts with a clean status; replaced URI grants are released.
     * [share] — links, notes, ratings and favourites are shared through the folder ([Places.sharedFolder]).
     */
    fun saveDest(ctx: Context, p: Prefs, target: Target?, fileUri: String, folderUri: String, keep: Int, share: Boolean) {
        val old = dest(p)
        val oldFile = p.autosaveUri
        val oldFolder = p.localFolderUri
        p.autosaveUri = fileUri
        p.localFolderUri = folderUri
        p.localTarget = target?.name.orEmpty()
        p.localKeep = keep
        p.localShare = share && target == Target.FOLDER
        if (old == null || !old.samePlace(dest(p))) clearStatus(p)
        p.localLinksBad = false; p.localShareSince = 0L; p.localShareMsg = ""   // the next sync says it again
        releaseUriIfUnused(ctx, p, oldFile)
        releaseUriIfUnused(ctx, p, oldFolder)
    }

    private fun clearStatus(p: Prefs) {
        p.localLast = 0L; p.localOk = false; p.localMsg = ""; p.localLastHash = ""; p.localLastDoc = ""
        p.localLaunchAt = 0L; p.localLaunchDoc = ""; p.localInstalled = 0L; p.localBefore = ""
    }

    /** When AppShelf was installed: tells this installation from an earlier one, whose settings Android's backup may have brought back. */
    private fun installedAt(ctx: Context): Long = ctx.packageManager.getPackageInfo(ctx.packageName, 0).firstInstallTime

    fun scheduledEnabled(p: Prefs): Boolean = target(p) != null && p.localSchedule().repeat != Repeat.OFF

    fun hasPersistedWritePermission(ctx: Context, uri: Uri): Boolean =
        hasPersistedWritePermission(
            ctx.contentResolver.persistedUriPermissions.map { it.uri.toString() to it.isWritePermission },
            uri.toString(),
        )

    /** Releases persisted URI permission only if no feature (local backup or APK backup) still references it. */
    fun releaseUriIfUnused(ctx: Context, p: Prefs, uriStr: String) {
        if (uriStr.isEmpty() || uriStr == p.apkFolderUri || uriStr == p.autosaveUri || uriStr == p.localFolderUri) return
        try {
            ctx.contentResolver.releasePersistableUriPermission(
                Uri.parse(uriStr),
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        } catch (_: Exception) {
            // Provider may have already revoked the permission
        }
    }

    fun displayName(ctx: Context, uri: Uri): String = try {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: uri.lastPathSegment.orEmpty()
    } catch (_: Exception) {
        uri.lastPathSegment.orEmpty()
    }

    /** Asks the provider for the name unless the ID is a path: call on a background thread, like [displayName]. */
    fun folderDisplayName(ctx: Context, treeUri: Uri): String {
        val fromPath = formatFolderLabel(treeUri.lastPathSegment)
        if (hasPathIds(treeUri.authority) && fromPath.isNotEmpty()) return fromPath
        return try {
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
            ctx.contentResolver.query(docUri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }.orEmpty().ifEmpty { fromPath }
        } catch (_: Exception) {
            fromPath
        }
    }

    fun targetDisplayName(ctx: Context, p: Prefs): String? = when (target(p)) {
        Target.FILE -> displayName(ctx, Uri.parse(p.autosaveUri)).ifEmpty { FILE }
        Target.FOLDER -> folderDisplayName(ctx, Uri.parse(p.localFolderUri)).ifEmpty { FILE }
        null -> null
    }

    /** Name of the single file that every save rewrites: the picked file, or this phone's file in a folder with one version. */
    fun rewrittenFileName(ctx: Context, p: Prefs): String? = dest(p)?.let {
        when {
            it.target == Target.FILE -> displayName(ctx, Uri.parse(it.uri))
            it.keep <= 1 -> baseName(Apps.shortName(ctx))
            else -> null
        }
    }

    /** Whether a file called [name] looks like one of this phone's versions in the backup folder, which later saves delete. */
    fun mayBePruned(ctx: Context, p: Prefs, name: String): Boolean =
        dest(p)?.let { it.target == Target.FOLDER && mayBePruned(name, baseName(Apps.shortName(ctx)), it.keep) } == true

    /** Whether a file called [name] looks like a list that another phone keeps in the same backup folder. */
    fun isOfOtherPhone(ctx: Context, p: Prefs, name: String): Boolean =
        dest(p)?.target == Target.FOLDER && FolderFiles.phone(name).let { it != null && it != phoneName(Apps.shortName(ctx)) }

    /**
     * Whether [uri] is a file that local backup writes itself: the picked file, or by its name this phone's file, one of its versions
     * or a file of another phone: the name alone does not say that, so it must be in the folder, and not empty, as the system picker makes a new
     * one. Asks the provider: call on a background thread.
     */
    fun isOwnFile(ctx: Context, p: Prefs, uri: Uri): Boolean {
        val d = dest(p) ?: return false
        if (d.target == Target.FILE && d.uri == uri.toString()) return true
        val name = displayName(ctx, uri)
        return name == rewrittenFileName(ctx, p) || mayBePruned(ctx, p, name) || isOfOtherPhone(ctx, p, name) &&
            runCatching { folderFiles(ctx, Uri.parse(d.uri), complete = false).any { it.name == name && it.size > 0 } }.getOrDefault(true)
    }

    /** The user has overwritten the file [name]. If it is a version of this phone, the next save on launch must not be skipped as unchanged, nor replace it. */
    fun changedByHand(ctx: Context, p: Prefs, name: String) {
        if (mayBePruned(ctx, p, name)) { p.localLastHash = ""; p.localLaunchDoc = "" }
    }

    private fun folderChildren(ctx: Context, treeUri: Uri, complete: Boolean): List<Pair<String, String>> =
        folderFiles(ctx, treeUri, complete).map { it.id to it.name }

    private fun writeFile(ctx: Context, uri: Uri, data: ByteArray): String {
        ctx.contentResolver.openOutputStream(uri, "wt")?.use { it.write(data) }
            ?: throw IOException(ctx.getString(R.string.lb_e_open))
        return displayName(ctx, uri).ifEmpty { FILE }
    }

    /**
     * What was written: the label to show and, in folder mode, the new document's ID. [before] — the name of the list from before this
     * installation that must stay, empty — there is none; null — not known yet, so the next save looks again.
     */
    private class Written(val label: String, val docId: String = "", val before: String? = null)

    /**
     * Writes into the folder. A new document that could not be written is removed again, so it never counts as a version.
     * [prune] removes versions beyond the limit; [replaces] is an earlier version of the same burst that this one supersedes.
     * [before] — see [Written]; null — this installation has not saved here yet. Then a list that is already there may be what the user is about to
     * restore after a reset of the phone: if it has apps that [snap] lacks, a copy of it stays.
     */
    private fun writeFolder(ctx: Context, d: Dest, prune: Boolean, replaces: String, snap: Snapshot, data: ByteArray, before: String?): Written {
        val cr = ctx.contentResolver
        val treeUri = Uri.parse(d.uri)
        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        fun doc(id: String) = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
        fun write(uri: Uri, mode: String, bytes: ByteArray = data) = cr.openOutputStream(uri, mode)?.use { it.write(bytes) }
            ?: throw IOException(ctx.getString(R.string.lb_e_open))
        fun create(name: String, bytes: ByteArray = data): Uri {
            val uri = DocumentsContract.createDocument(cr, doc(treeDocId), Format.JSON.mime, name)
                ?: throw IOException(ctx.getString(R.string.lb_e_create, name))
            try {
                write(uri, "w", bytes)
            } catch (e: Exception) {
                runCatching { DocumentsContract.deleteDocument(cr, uri) }
                throw e
            }
            return uri
        }

        // a dated version needs no complete list: its name is not there yet. The single file would be written a second time without it
        var whole = d.keep <= 1 || before == null
        val children = try {
            folderChildren(ctx, treeUri, whole)
        } catch (e: IOException) {
            if (d.keep <= 1 || !whole) throw e
            whole = false
            folderChildren(ctx, treeUri, false)
        }
        val base = baseName(Apps.shortName(ctx))
        val name = targetFileName(base, d.keep, snap.created)
        fun text(id: String) = (cr.openInputStream(doc(id)) ?: throw IOException(ctx.getString(R.string.lb_e_read))).use { it.readBytes() }
        /** Find the list from before this installation; the single file is copied under the name of a version, because it will be overwritten. */
        fun setAside(): String {
            for ((id, file) in atRisk(children, base, d.keep).take(5)) {
                val bytes = text(id)
                val old = runCatching { ListFile.read(bytes.toString(Charsets.UTF_8)) }.getOrNull() ?: continue
                if (!knowsMore(old, snap)) continue
                if (d.keep > 1) return file
                val copy = ListFile.versionName(base, old.created)
                if (findExistingDocId(children, copy) == null) create(copy, bytes)
                return copy
            }
            return ""
        }
        // where nothing is overwritten now, a list that cannot be read must not stop the save
        val kept = before ?: if (d.keep <= 1) setAside() else if (whole) runCatching { setAside() }.getOrNull() else null
        val existingId = findExistingDocId(children, name)
        var safety = findExistingDocId(children, safetyName(base))?.let { doc(it) }
        val docUri = if (existingId == null) create(name) else {
            // "wt" empties the file first, so keep a complete copy beside it until the overwrite has succeeded.
            // A readable copy left by a failed run may be the only good one: use it as it is.
            val left = safety
            if (left == null) safety = create(safetyName(base))
            else if (!readable(ctx, left)) write(left, "wt")
            doc(existingId).also { write(it, "wt") }
        }
        safety?.let { runCatching { DocumentsContract.deleteDocument(cr, it) } }

        val docId = DocumentsContract.getDocumentId(docUri)
        // not before it is known which older list must stay
        if (prune && d.keep > 1 && kept != null) runCatching {
            // Best effort: the backup itself has succeeded
            val replaced = children.filter { it.first == replaces && it.first != docId }.map { it.first }
            replaced.forEach { runCatching { DocumentsContract.deleteDocument(cr, doc(it)) } }
            for (oldId in filesToDelete(folderChildren(ctx, treeUri, false), base, d.keep, docId, kept))
                runCatching { DocumentsContract.deleteDocument(cr, doc(oldId)) }
        }
        val actualName = displayName(ctx, docUri).ifEmpty { name }
        val folder = folderDisplayName(ctx, treeUri)
        return Written(if (folder.isNotEmpty()) "$folder/$actualName" else actualName, docId, kept)
    }

    /** Whether the last saved version is still in the folder: the user may have deleted it, or access may be gone. */
    private fun lastVersionExists(ctx: Context, d: Dest, docId: String): Boolean = docId.isNotEmpty() && runCatching {
        val uri = DocumentsContract.buildDocumentUriUsingTree(Uri.parse(d.uri), docId)
        ctx.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)!!.use { it.moveToFirst() }
    }.getOrDefault(false)

    private fun readable(ctx: Context, uri: Uri): Boolean = runCatching {
        ctx.contentResolver.openInputStream(uri)!!.use { ListFile.read(it.readBytes().toString(Charsets.UTF_8)) }
    }.isSuccess

    /**
     * Writes the app list locally on a background thread, without a network request of its own. Afterwards, if the user has turned that
     * on, links, notes, ratings and favourites are shared through the folder.
     * [scheduled] runs only while a scheduled backup is still due: another run may have done it while this one waited.
     * [once] saves to a destination that is not confirmed yet ("Save now" in the dialog): nothing is pruned, and the
     * saved settings and the status of another destination stay as they are.
     */
    fun run(ctx: Context, scheduled: Boolean = false, onLaunch: Boolean = false, apps: List<AppInfo>? = null, once: Dest? = null): Result {
        val r = save(ctx, scheduled, onLaunch, apps, once)
        // Outside the lock, and only a scheduled run waits for it: another sync may be waiting for the server. On launch the folder is synced anyway
        if (r.ok && !r.skipped && once == null && !onLaunch) {
            val app = ctx.applicationContext
            if (scheduled) share(app) else Thread { share(app) }.start()
        }
        return r
    }

    /** Share links, notes, ratings and favourites through the folder, if the user wants it. */
    private fun share(ctx: Context) {
        Places.sharedFolder(ctx)?.let { folder -> runCatching { LinkStore.sync(ctx, listOf(folder)) } }
    }

    @Synchronized
    private fun save(ctx: Context, scheduled: Boolean, onLaunch: Boolean, apps: List<AppInfo>?, once: Dest?): Result {
        val p = Prefs(ctx)
        val d = once ?: dest(p) ?: return Result(false, ctx.getString(R.string.lb_no_dest), false)
        if (scheduled && !p.localPending) return Result(true, p.localMsg, false, skipped = true)
        var hash = ""
        var writtenDoc = ""
        var launchAt = 0L
        var launchDoc = ""
        val installed = installedAt(ctx)
        var before: String? = null
        val r = try {
            val snap = Apps.snapshot(ctx, apps ?: Apps.load(ctx).also { HistoryStore.look(ctx, it) }, p)
            // an empty list would replace a good one
            if (snap.apps.isEmpty()) throw IllegalStateException(ctx.getString(R.string.sc_none))
            hash = contentFingerprint(snap)
            val burst = onLaunch && inLaunchBurst(p.localLaunchAt, snap.created)
            if (onLaunch && shouldSkipLaunchSave(d.target, d.keep, hash, p.localLastHash, p.localOk) &&
                lastVersionExists(ctx, d, p.localLastDoc)
            ) {
                // The version already there starts the burst: changes that follow must not count as its first version
                if (!burst) p.localLaunchDoc = ""
                p.localLaunchAt = snap.created
                return Result(true, p.localMsg, false, skipped = true)
            }
            val data = ListFile.write(snap, Format.JSON).toByteArray(Charsets.UTF_8)
            val w = when (d.target) {
                Target.FILE -> Written(writeFile(ctx, Uri.parse(d.uri), data))
                Target.FOLDER -> writeFolder(ctx, d, prune = once == null, if (burst) p.localLaunchDoc else "", snap, data,
                    p.localBefore.takeIf { p.localInstalled == installed && d.samePlace(dest(p)) })
            }
            writtenDoc = w.docId
            before = w.before
            launchAt = snap.created
            launchDoc = if (burst) w.docId else ""
            p.lastSaved = snap.created
            p.lastSavedName = w.label
            Result(true, w.label, false)
        } catch (e: Exception) {
            Result(false, error(ctx, e), shouldRetry(e, isElsewhere(Uri.parse(d.uri).authority)))
        }
        // The destination may be unconfirmed, or changed while saving: its result says nothing about the saved one
        val saved = dest(p)
        if (d.samePlace(saved)) {
            p.localPending = nextPendingAfterRun(p.localPending, r.ok, r.retry)
            if (r.ok) {
                // a save that is not confirmed yet prunes nothing, and the next one looks again
                before?.takeIf { once == null }?.let { p.localBefore = it; p.localInstalled = installed }
                if (d == saved) { p.localLastHash = hash; p.localLastDoc = writtenDoc }
                if (onLaunch) { p.localLaunchAt = launchAt; p.localLaunchDoc = launchDoc }
            }
            p.localLast = System.currentTimeMillis()
            p.localOk = r.ok
            p.localMsg = r.message
        }
        refreshScreen()
        return r
    }

    fun error(ctx: Context, e: Exception): String = when (e) {
        is SecurityException -> ctx.getString(R.string.lb_e_perm)
        is FileNotFoundException -> ctx.getString(R.string.lb_e_missing)
        else -> e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
    }

    /** Summary/status line for MainActivity and SaveDialog; null when no error and no schedule active. */
    fun statusLine(ctx: Context, p: Prefs, timeFmt: SimpleDateFormat, nextFmt: SimpleDateFormat): Pair<String, Boolean>? {
        val hasTarget = target(p) != null
        // Settings brought from another phone include the schedule but not where to save
        if (!hasTarget && p.localSchedule().repeat != Repeat.OFF) return ctx.getString(R.string.lb_line_no_dest) to true
        if (p.localLast > 0 && !p.localOk && hasTarget)
            return ctx.getString(R.string.lb_line_fail, timeFmt.format(Date(p.localLast)), p.localMsg) to true
        if (hasTarget && p.localShare && p.localLinksBad) return ctx.getString(R.string.lb_line_links) to true
        if (hasTarget && p.localShare && tellsSharing(p.localShareSince, System.currentTimeMillis()))
            return ctx.getString(R.string.lb_line_share, p.localShareMsg) to true
        if (p.localPending && scheduledEnabled(p))
            return ctx.getString(R.string.lb_line_pending) to false
        val next = p.localNext.takeIf { scheduledEnabled(p) && it > 0 } ?: return null
        return ctx.getString(R.string.lb_line_next, nextFmt.format(Date(next))) to false
    }

    /** Disables local backup completely, releases unused URI grants, and cancels alarms/jobs. */
    fun turnOff(ctx: Context) {
        val p = Prefs(ctx)
        val oldFile = p.autosaveUri
        val oldFolder = p.localFolderUri
        p.localTarget = ""
        p.autosaveUri = ""
        p.localFolderUri = ""
        p.localOnLaunch = false
        p.localShare = false
        p.setLocalSchedule(p.localSchedule().copy(repeat = Repeat.OFF))
        p.localNext = 0L
        p.localPending = false
        clearStatus(p)
        releaseUriIfUnused(ctx, p, oldFile)
        releaseUriIfUnused(ctx, p, oldFolder)
        schedule(ctx)
    }

    // ---------- scheduling (offline AlarmManager + JobScheduler) ----------

    private fun alarm(ctx: Context) = PendingIntent.getBroadcast(
        ctx,
        ALARM_REQ,
        Intent(ctx, SyncReceiver::class.java).setAction(ACTION_RUN),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Arms the next local backup alarm after [after] and 3-hour watchdog, or cancels both when disabled. */
    fun schedule(ctx: Context, after: Long = System.currentTimeMillis()) {
        val p = Prefs(ctx)
        val am = ctx.getSystemService(AlarmManager::class.java)
        val next = if (target(p) == null) null else p.localSchedule().next(after)
        p.localNext = next ?: 0L
        val js = ctx.getSystemService(JobScheduler::class.java)
        if (next == null) {
            am.cancel(alarm(ctx))
            js.cancel(JOB_ID)
            js.cancel(WATCH_ID)
            p.localPending = false
            return
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, alarm(ctx))
        if (js.getPendingJob(WATCH_ID) == null) js.schedule(
            JobInfo.Builder(WATCH_ID, ComponentName(ctx, SyncJob::class.java))
                .setPeriodic(WATCH_EVERY)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE)
                .setPersisted(true)
                .build(),
        )
    }

    private fun catchUp(p: Prefs): Boolean {
        val enabled = scheduledEnabled(p)
        val now = System.currentTimeMillis()
        if (enabled && p.localNext in 1..now) p.localPending = true
        return isDueCatchUp(enabled, p.localNext, p.localPending, now)
    }

    /** Watchdog tick: catch up a missed scheduled backup and re-arm the alarm. */
    fun watch(ctx: Context) {
        val p = Prefs(ctx)
        val missed = catchUp(p)
        schedule(ctx)
        if (missed) run(ctx, scheduled = true)
    }

    /** Called on boot, update, time change, and app start: enqueue missed backup and re-arm alarm. */
    fun ensure(ctx: Context) {
        if (catchUp(Prefs(ctx))) enqueue(ctx)
        schedule(ctx)
    }

    /** Alarm fired: execute local backup immediately and enqueue backoff retry on transient I/O errors. */
    fun fromAlarm(ctx: Context) {
        val p = Prefs(ctx)
        if (!scheduledEnabled(p)) return
        p.localPending = true
        val r = run(ctx, scheduled = true)
        if (!r.ok && r.retry) enqueue(ctx)
    }

    /** Schedules an offline catch-up/retry job (setOverrideDeadline(0) satisfies API 26-28 constraint check). */
    fun enqueue(ctx: Context) {
        ctx.getSystemService(JobScheduler::class.java).schedule(
            JobInfo.Builder(JOB_ID, ComponentName(ctx, SyncJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE)
                .setOverrideDeadline(0L)
                .setBackoffCriteria(10 * 60_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .setPersisted(true)
                .build(),
        )
    }
}
