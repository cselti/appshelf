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

    /** [older] — nothing was saved, because the single file has this list, with apps that the phone lacks: ask the user ([askOlder]). */
    class Result(val ok: Boolean, val message: String, val retry: Boolean, val skipped: Boolean = false, val older: Snapshot? = null)

    /** See [Result.older]. */
    private class Older(val list: Snapshot, message: String) : Exception(message)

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

    /**
     * Before the first save of an installation: find the list from before it, among the files there ([children]: how to read them, and their names), and
     * return its name, so that it is never deleted; empty — there is none that knows more than [snap]. The single file will be overwritten: it is
     * copied under the name of a version. Also for the WebDAV server.
     */
    fun setAside(children: List<Pair<String, String>>, base: String, keep: Int, snap: Snapshot, read: (String) -> ByteArray, copy: (String, ByteArray) -> Unit): String {
        for ((id, file) in atRisk(children, base, keep).take(5)) {
            val bytes = read(id)
            val old = runCatching { ListFile.read(bytes.toString(Charsets.UTF_8)) }.getOrNull() ?: continue
            if (!knowsMore(old, snap)) continue
            if (keep > 1) return file
            val name = ListFile.versionName(base, old.created)
            if (findExistingDocId(children, name) == null) copy(name, bytes)
            return name
        }
        return ""
    }

    /** Whether [name] is one of the dated versions of [base] that later saves delete. */
    fun mayBePruned(name: String, base: String, keep: Int): Boolean = keep > 1 && ListFile.isVersionOf(name, base)

    /** Deterministic SHA-256 of snapshot content (excluding timestamp) to avoid redundant on-launch versions. */
    fun contentFingerprint(s: Snapshot): String {
        return sha256(ListFile.write(s.copy(created = 0L), Format.JSON).toByteArray(Charsets.UTF_8))
    }

    fun sha256(bytes: ByteArray): String {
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
        e is SecurityException || e is TooLarge || e is FileNotFoundException && !elsewhere -> LASTING
        since in LASTING + 1..now -> since
        else -> now
    }

    /** Is a failure of sharing since [since] worth telling the user [now]? What may pass by itself only after a day. */
    fun tellsSharing(since: Long, now: Long): Boolean = since == LASTING || since > 0 && now - since > 24 * 60 * 60 * 1000L

    /** Has a place failed for so long ([since], 0 — not) that only the next scheduled time tries again? It may have been deleted for good. */
    fun givesUp(since: Long, now: Long): Boolean = since > 0 && now - since > 24 * 60 * 60 * 1000L

    /**
     * Whose the list of the [phone] saved at [savedAt] is, for the phone called [me] now: also its own if it was called [phone] until then. [former]
     * has all names it has saved under, and when the last time was.
     */
    fun owner(phone: String, savedAt: Long, me: String, former: Map<String, Long>): String = if (former[phone]?.let { savedAt <= it } == true) me else phone

    /**
     * Does another phone save under the same name? Then there is a version newer than [last], the newest one of this phone. The names are compared,
     * and not the times in them: after a journey the clock of this phone may show less than before.
     */
    fun clash(names: List<String>, base: String, last: String): Boolean = ListFile.isVersionOf(last, base) && names.any { ListFile.isVersionOf(it, base) && it > last }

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

    /** What this phone is called in the folder: the name that the user has given it there, or that of Android. Goes into [baseName] and [phoneName]. */
    fun device(ctx: Context, p: Prefs): String = ListFile.safeName(p.localName).ifEmpty { Apps.shortName(ctx) }

    fun target(p: Prefs): Target? = resolveTarget(p.localTarget, p.autosaveUri, p.localFolderUri)

    /** The saved destination; null when none is configured. */
    fun dest(p: Prefs): Dest? = target(p)?.let { Dest(it, if (it == Target.FILE) p.autosaveUri else p.localFolderUri, p.localKeep) }

    /**
     * Stores the destination confirmed in the dialog. A new place starts with a clean status; replaced URI grants are released.
     * [share] — links, notes, ratings and favourites are shared through the folder ([Places.sharedFolder]). [name] — see [Prefs.localName].
     */
    fun saveDest(ctx: Context, p: Prefs, target: Target?, fileUri: String, folderUri: String, keep: Int, share: Boolean, name: String) {
        val old = dest(p)
        val oldName = device(ctx, p)
        val oldFile = p.autosaveUri
        val oldFolder = p.localFolderUri
        p.autosaveUri = fileUri
        p.localFolderUri = folderUri
        p.localTarget = target?.name.orEmpty()
        p.localKeep = keep
        p.localShare = share && target == Target.FOLDER
        p.localName = ListFile.safeName(name)
        val moved = old == null || !old.samePlace(dest(p))
        if (moved) p.localNames = emptyMap()
        // under another name the files there may be those of another phone, as in a new place
        if (moved || device(ctx, p) != oldName) clearStatus(p)
        p.localLinksBad = false; p.localShareSince = 0L; p.localShareMsg = ""; p.localShareSynced = 0L   // the next sync says it again
        releaseUriIfUnused(ctx, p, oldFile)
        releaseUriIfUnused(ctx, p, oldFolder)
    }

    private fun clearStatus(p: Prefs) {
        p.localLast = 0L; p.localOk = false; p.localMsg = ""; p.localLastHash = ""; p.localLastDoc = ""
        p.localLaunchAt = 0L; p.localLaunchDoc = ""; p.localInstalled = 0L; p.localBefore = ""
        p.localLastFile = ""; p.localLastCreated = 0L; p.localLastSum = ""; p.localLastSize = 0L; p.localClash = 0L; p.localFailing = 0L
    }

    /** When AppShelf was installed: tells this installation from an earlier one, whose settings Android's backup may have brought back. */
    internal fun installedAt(ctx: Context): Long = ctx.packageManager.getPackageInfo(ctx.packageName, 0).firstInstallTime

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
            it.keep <= 1 -> baseName(device(ctx, p))
            else -> null
        }
    }

    /** Whether a file called [name] looks like one of this phone's versions in the backup folder, which later saves delete. */
    fun mayBePruned(ctx: Context, p: Prefs, name: String): Boolean =
        dest(p)?.let { it.target == Target.FOLDER && mayBePruned(name, baseName(device(ctx, p)), it.keep) } == true

    /** Whether a file called [name] looks like a list that another phone keeps in the same backup folder. */
    fun isOfOtherPhone(ctx: Context, p: Prefs, name: String): Boolean =
        dest(p)?.target == Target.FOLDER && FolderFiles.phone(name)?.let {
            val me = phoneName(device(ctx, p))
            owner(it, FolderFiles.savedAt(name) ?: 0, me, p.localNames) != me
        } == true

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
     * installation that must stay, empty — there is none; null — not known yet, so the next save looks again. [clash] — another phone uses the [name] too.
     */
    private class Written(val label: String, val docId: String = "", val before: String? = null, val name: String = "", val clash: Boolean = false)

    /**
     * Writes into the folder. A new document that could not be written is removed again, so it never counts as a version.
     * [prune] removes versions beyond the limit; [replaces] is an earlier version of the same burst that this one supersedes.
     * [before] — see [Written]; null — this installation has not saved here yet. Then a list that is already there may be what the user is about to
     * restore after a reset of the phone: if it has apps that [snap] lacks, a copy of it stays.
     */
    private fun writeFolder(ctx: Context, p: Prefs, d: Dest, prune: Boolean, replaces: String, snap: Snapshot, data: ByteArray, before: String?): Written {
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
        val base = baseName(device(ctx, p))
        val name = targetFileName(base, d.keep, snap.created)
        fun text(id: String) = (cr.openInputStream(doc(id)) ?: throw IOException(ctx.getString(R.string.lb_e_read))).use { it.readLimited() }
        fun setAside() = setAside(children, base, d.keep, snap, ::text) { name, bytes -> create(name, bytes) }
        // where nothing is overwritten now, a list that cannot be read must not stop the save
        val kept = before ?: if (d.keep <= 1) setAside() else if (whole) runCatching { setAside() }.getOrNull() else null
        val existingId = findExistingDocId(children, name)
        // the single file: an edited list keeps its date, so a later one is from another phone
        val clash = if (d.keep > 1) clash(children.map { it.second }, base, p.localLastFile)
            else before != null && p.localLastCreated > 0 && existingId != null && runCatching { ListFile.read(text(existingId).toString(Charsets.UTF_8)).created > p.localLastCreated }.getOrDefault(false)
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
        return Written(if (folder.isNotEmpty()) "$folder/$actualName" else actualName, docId, kept, name, clash)
    }

    /**
     * Is the last saved version still in the folder as it was written? null — not there: the user may have deleted it, or access may be gone; false — it
     * was changed since, maybe by another phone with the same folder. In the folder of another app, which may be a cloud, only its size is compared.
     */
    private fun lastVersionSame(ctx: Context, p: Prefs, d: Dest): Boolean? = if (p.localLastDoc.isEmpty()) null else runCatching {
        val uri = DocumentsContract.buildDocumentUriUsingTree(Uri.parse(d.uri), p.localLastDoc)
        val size = ctx.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_SIZE), null, null, null)!!.use {
            if (!it.moveToFirst()) return null
            if (it.columnCount == 0 || it.isNull(0)) 0L else it.getLong(0)
        }
        when {
            p.localLastSum.isEmpty() -> true   // written by an older version
            size > 0 && size != p.localLastSize -> false
            isElsewhere(uri.authority) -> true
            else -> sha256(ctx.contentResolver.openInputStream(uri)!!.use { it.readLimited() }) == p.localLastSum
        }
    }.getOrNull()

    /** The list in the single file [uri] if it has apps that [snap] lacks; null — it has not, or is new or no list. */
    private fun olderList(ctx: Context, uri: Uri, snap: Snapshot): Snapshot? {
        val bytes = try {
            ctx.contentResolver.openInputStream(uri)?.use { it.readLimited() } ?: return null
        } catch (e: IOException) {
            val size = runCatching { ctx.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { if (it.moveToFirst()) it.getLong(0) else 0L } }.getOrNull() ?: 0L
            if (size > 0) throw e
            return null   // some apps cannot open a file that was just made
        }
        return runCatching { ListFile.read(bytes.toString(Charsets.UTF_8)) }.getOrNull()?.takeIf { knowsMore(it, snap) }
    }

    private fun readable(ctx: Context, uri: Uri): Boolean = runCatching {
        ctx.contentResolver.openInputStream(uri)!!.use { ListFile.read(it.readLimited().toString(Charsets.UTF_8)) }
    }.isSuccess

    /**
     * Writes the app list locally on a background thread, without a network request of its own. Afterwards, if the user has turned that
     * on, links, notes, ratings and favourites are shared through the folder.
     * [scheduled] runs only while a scheduled backup is still due: another run may have done it while this one waited.
     * [once] saves to a destination that is not confirmed yet ("Save now" in the dialog): nothing is pruned, and the
     * saved settings and the status of another destination stay as they are. [sure] — the user has agreed to replace [Result.older].
     */
    fun run(ctx: Context, scheduled: Boolean = false, onLaunch: Boolean = false, apps: List<AppInfo>? = null, once: Dest? = null, sure: Boolean = false): Result {
        val r = save(ctx, scheduled, onLaunch, apps, once, sure)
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
    private fun save(ctx: Context, scheduled: Boolean, onLaunch: Boolean, apps: List<AppInfo>?, once: Dest?, sure: Boolean): Result {
        val p = Prefs(ctx)
        val d = once ?: dest(p) ?: return Result(false, ctx.getString(R.string.lb_no_dest), false)
        if (scheduled && !p.localPending) return Result(true, p.localMsg, false, skipped = true)
        var hash = ""
        var writtenDoc = ""
        var launchAt = 0L
        var launchDoc = ""
        val installed = installedAt(ctx)
        // settings of an earlier installation, from Android's backup, are older than this one; a version before this mark was noted has just saved here
        val known = d.samePlace(dest(p)) && (p.localInstalled == installed || p.localInstalled == 0L && p.localOk && p.localLast > installed)
        var w: Written? = null
        var size = 0L; var sum = ""
        val r = try {
            val snap = Apps.snapshot(ctx, apps ?: Apps.load(ctx).also { HistoryStore.look(ctx, it) }, p)
            // an empty list would replace a good one
            if (snap.apps.isEmpty()) throw IllegalStateException(ctx.getString(R.string.sc_none))
            hash = contentFingerprint(snap)
            val burst = onLaunch && inLaunchBurst(p.localLaunchAt, snap.created)
            val same = if (onLaunch && d.target == Target.FOLDER && d.keep > 1) lastVersionSame(ctx, p, d) else null
            if (onLaunch && shouldSkipLaunchSave(d.target, d.keep, hash, p.localLastHash, p.localOk) && same == true) {
                // The version already there starts the burst: changes that follow must not count as its first version
                if (!burst) p.localLaunchDoc = ""
                p.localLaunchAt = snap.created
                return Result(true, p.localMsg, false, skipped = true)
            }
            val data = ListFile.write(snap, Format.JSON).toByteArray(Charsets.UTF_8)
            size = data.size.toLong(); sum = sha256(data)
            val done = when (d.target) {
                Target.FILE -> {
                    // no copy can be put beside it: AppShelf may use only this file
                    if (!known && !sure) olderList(ctx, Uri.parse(d.uri), snap)?.let { old ->
                        val n = snap.apps.mapTo(HashSet()) { it.pkg }.let { have -> old.apps.count { it.pkg !in have } }
                        throw Older(old, ctx.resources.getQuantityString(R.plurals.lb_e_older, n, n))
                    }
                    Written(writeFile(ctx, Uri.parse(d.uri), data), before = "")
                }
                // one that was changed by hand is not replaced
                Target.FOLDER -> writeFolder(ctx, p, d, prune = once == null, if (burst && same != false) p.localLaunchDoc else "", snap, data, p.localBefore.takeIf { known })
            }
            w = done
            writtenDoc = done.docId
            launchAt = snap.created
            launchDoc = if (burst) done.docId else ""
            p.lastSaved = snap.created
            p.lastSavedName = done.label
            Result(true, done.label, false)
        } catch (e: Older) {
            Result(false, e.message.orEmpty(), false, older = e.list)
        } catch (e: Exception) {
            val elsewhere = isElsewhere(Uri.parse(d.uri).authority)
            Result(false, error(ctx, e, elsewhere), shouldRetry(e, elsewhere) && !givesUp(p.localFailing, System.currentTimeMillis()))
        }
        // The destination may be unconfirmed, or changed while saving: its result says nothing about the saved one
        val saved = dest(p)
        if (d.samePlace(saved)) {
            p.localPending = nextPendingAfterRun(p.localPending, r.ok, r.retry)
            if (r.ok) {
                // a save that is not confirmed yet prunes nothing, and the next one looks again
                w?.before?.takeIf { once == null }?.let { p.localBefore = it; p.localInstalled = installed }
                w?.name?.takeIf { it.isNotEmpty() }?.let { name ->
                    val now = System.currentTimeMillis()
                    p.localNames += phoneName(device(ctx, p)) to now
                    if (ListFile.isVersionOf(name, baseName(device(ctx, p)))) p.localLastFile = maxOf(p.localLastFile, name)
                    p.localLastCreated = launchAt; p.localLastSum = sum; p.localLastSize = size
                    if (w?.clash == true) p.localClash = now
                }
                p.localFailing = 0L
                if (d == saved) { p.localLastHash = hash; p.localLastDoc = writtenDoc }
                if (onLaunch) { p.localLaunchAt = launchAt; p.localLaunchDoc = launchDoc }
            }
            else if (r.retry && p.localFailing == 0L) p.localFailing = System.currentTimeMillis()
            p.localLast = System.currentTimeMillis()
            p.localOk = r.ok
            p.localMsg = r.message
        }
        refreshScreen()
        return r
    }

    /** [elsewhere] — see [isElsewhere]: a file that is not found may only be out of reach. */
    fun error(ctx: Context, e: Exception, elsewhere: Boolean = false): String = fileError(ctx, e) ?: when (e) {
        is SecurityException -> ctx.getString(R.string.lb_e_perm)
        is FileNotFoundException -> ctx.getString(if (elsewhere) R.string.lb_e_away else R.string.lb_e_missing)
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
        if (hasTarget && p.localClash > 0 && System.currentTimeMillis() - p.localClash < 7 * 24 * 60 * 60 * 1000L)
            return ctx.getString(R.string.lb_line_clash, phoneName(device(ctx, p))) to true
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
        p.localNames = emptyMap()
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
