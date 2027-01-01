package io.github.xtratter.appshelf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.FileNotFoundException
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

class LocalBackupTest {
    private val tz = TimeZone.getTimeZone("UTC")
    private fun ts(s: String) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).apply { timeZone = tz }.parse(s)!!.time

    private val sampleApps = listOf(
        AppInfo("AppShelf", "io.github.xtratter.appshelf", "1.38.3", 90, "org.fdroid.fdroid", firstInstall = 1_700_000_000_000),
        AppInfo("Signal", "org.thoughtcrime.securesms", "7.10", 1420, "com.android.vending", firstInstall = 1_710_000_000_000),
    )

    private val base = LocalBackup.baseName("Pixel 8")

    @Test
    fun targetFileNameUsesFixedNameForSingleVersionAndTimestampOtherwise() {
        val ms = ts("2026-10-20 21:05:09")
        for (keep in listOf(1, 0, -5)) assertEquals("AppShelf-Pixel 8.json", LocalBackup.targetFileName(base, keep, ms, tz))
        for (keep in listOf(2, 10)) assertEquals("AppShelf-Pixel 8_2026-10-20_210509.json", LocalBackup.targetFileName(base, keep, ms, tz))
    }

    @Test
    fun filesToDeletePrunesOnlyOldestVersionedFiles() {
        val children = listOf(
            "id-plain" to "AppShelf-Pixel 8.json",
            "id-1" to "AppShelf-Pixel 8_2026-10-18_210000.json",
            "id-3" to "AppShelf-Pixel 8_2026-10-20_210000.json",
            "id-2" to "AppShelf-Pixel 8_2026-10-19_210000.json",
            "id-4" to "AppShelf-Pixel 8_2026-10-21_210000.json",
            "id-safety" to LocalBackup.safetyName(base),
            "id-note" to "notes.md",
        )
        fun deleted(keep: Int) = LocalBackup.filesToDelete(children, base, keep, "id-4").sorted()
        assertEquals(emptyList<String>(), deleted(1))
        assertEquals(emptyList<String>(), deleted(10))
        assertEquals(emptyList<String>(), deleted(4))
        assertEquals(listOf("id-1"), deleted(3))
        assertEquals(listOf("id-1", "id-2"), deleted(2))
    }

    @Test
    fun aListFromBeforeTheInstallationStays() {
        val children = (10..14).map { "id-$it" to LocalBackup.targetFileName(base, 3, ts("2026-10-$it 21:00:00"), tz) } + ("id-plain" to base)
        assertEquals(listOf("id-plain"), LocalBackup.atRisk(children, base, 1).map { it.first })
        assertEquals("the newest first", listOf("id-14", "id-13", "id-12", "id-11", "id-10"), LocalBackup.atRisk(children, base, 3).map { it.first })
        assertEquals("the oldest would go first, but it stays", listOf("id-11", "id-12"),
            LocalBackup.filesToDelete(children, base, 2, "id-14", spare = children[0].second).sorted())

        val full = Snapshot(1, "Pixel 8", sampleApps)
        assertTrue("the phone was reset", LocalBackup.knowsMore(full, full.copy(apps = sampleApps.take(1))))
        assertFalse(LocalBackup.knowsMore(full, full.copy(created = 2)))
        assertFalse("the phone has more", LocalBackup.knowsMore(full.copy(apps = sampleApps.take(1)), full))
    }

    @Test
    fun theFirstSaveAfterAResetKeepsTheOldList() {
        fun list(created: String, n: Int) = Snapshot(ts(created), "Pixel 8", (1..n).map { AppInfo("App $it", "app$it") })
        val reset = list("2026-12-31 08:00:00", 2)
        for (b in listOf(base, Sync.FILE)) {
            val files = linkedMapOf<String, ByteArray>()
            fun put(name: String, s: Snapshot) { files[name] = ListFile.write(s, Format.JSON).toByteArray() }
            fun aside(keep: Int, now: Snapshot = reset) = LocalBackup.setAside(files.keys.map { it to it }, b, keep, now, { files.getValue(it) }) { n, bytes -> files[n] = bytes }
            assertEquals("nothing is there", "", aside(1)); assertEquals("", aside(10))

            val old = list("2026-12-30 21:00:00", 180)
            put(b, old)
            val copy = aside(1)
            assertEquals(ListFile.versionName(b, old.created), copy)
            assertEquals("a copy, because the file itself is overwritten", 180, ListFile.read(files.getValue(copy).toString(Charsets.UTF_8)).apps.size)
            assertEquals("once is enough", copy, aside(1)); assertEquals(2, files.size)

            files.clear()
            put(ListFile.versionName(b, ts("2026-12-29 21:00:00")), list("2026-12-29 21:00:00", 170))
            put(ListFile.versionName(b, old.created), old)
            put(ListFile.versionName(b, ts("2026-12-31 07:00:00")), list("2026-12-31 07:00:00", 1))   // already of the reset phone
            files[ListFile.versionName(b, ts("2026-12-31 07:30:00"))] = "{ cut off".toByteArray()
            assertEquals("the newest that knows more, no copy", ListFile.versionName(b, old.created), aside(10)); assertEquals(4, files.size)
            assertEquals("the phone was not reset", "", aside(10, list("2026-12-31 08:00:00", 200)))
            assertThrows("not taken for none", IOException::class.java) { LocalBackup.setAside(files.keys.map { it to it }, b, 10, reset, { throw IOException("offline") }) { _, _ -> } }
        }
    }

    @Test
    fun filesToDeleteLeavesOtherPhonesAlone() {
        val other = LocalBackup.baseName("POCO F3")
        val children = (10..19).map { "other-$it" to LocalBackup.targetFileName(other, 5, ts("2026-10-$it 21:00:00"), tz) } +
            (20..22).map { "mine-$it" to LocalBackup.targetFileName(base, 5, ts("2026-10-$it 21:00:00"), tz) }
        assertEquals(listOf("mine-20"), LocalBackup.filesToDelete(children, base, 2, "mine-22"))
        assertNotEquals(LocalBackup.targetFileName(other, 1, 0L, tz), LocalBackup.targetFileName(base, 1, 0L, tz))
    }

    @Test
    fun filesToDeleteNeverDeletesTheFileJustWritten() {
        // The clock was a year ahead and has been corrected: the new name sorts as the oldest
        val children = listOf(
            "old-1" to LocalBackup.targetFileName(base, 3, ts("2027-10-18 21:00:00"), tz),
            "old-2" to LocalBackup.targetFileName(base, 3, ts("2027-10-19 21:00:00"), tz),
            "old-3" to LocalBackup.targetFileName(base, 3, ts("2027-10-20 21:00:00"), tz),
            "new" to LocalBackup.targetFileName(base, 3, ts("2026-10-20 21:00:00"), tz),
        )
        assertEquals(listOf("old-1"), LocalBackup.filesToDelete(children, base, 3, "new"))
    }

    @Test
    fun mayBePrunedMatchesOnlyThisPhonesDatedVersions() {
        val version = LocalBackup.targetFileName(base, 10, ts("2026-10-20 21:00:00"), tz)
        assertTrue(LocalBackup.mayBePruned(version, base, 10))
        assertFalse("old versions stay when one file is kept", LocalBackup.mayBePruned(version, base, 1))
        assertFalse(LocalBackup.mayBePruned(base, base, 10))
        assertFalse(LocalBackup.mayBePruned(version, LocalBackup.baseName("POCO F3"), 10))
    }

    @Test
    fun launchBurstCoversOnlyRecentSaves() {
        val last = ts("2026-10-20 21:00:00")
        assertFalse(LocalBackup.inLaunchBurst(0L, last))
        assertTrue(LocalBackup.inLaunchBurst(last, last + 60_000))
        assertFalse(LocalBackup.inLaunchBurst(last, last + LocalBackup.LAUNCH_BURST))
        assertFalse("clock moved back", LocalBackup.inLaunchBurst(last, last - 60_000))
    }

    @Test
    fun samePlaceComparesTargetAndUriButNotKeep() {
        val d = LocalBackup.Dest(LocalBackup.Target.FOLDER, "content://a", 10)
        assertTrue(d.samePlace(d.copy(keep = 2)))
        assertFalse(d.samePlace(d.copy(uri = "content://b")))
        assertFalse(d.samePlace(d.copy(target = LocalBackup.Target.FILE)))
        assertFalse(d.samePlace(null))
    }

    @Test
    fun findExistingDocIdMatchesExactDisplayName() {
        val children = listOf("doc1" to "AppShelf.json", "doc2" to "AppShelf_2026-10-20_210000.json")
        assertEquals("doc1", LocalBackup.findExistingDocId(children, "AppShelf.json"))
        assertEquals("doc2", LocalBackup.findExistingDocId(children, "AppShelf_2026-10-20_210000.json"))
        assertNull(LocalBackup.findExistingDocId(children, "appshelf.json"))
        assertNull(LocalBackup.findExistingDocId(children, "missing.json"))
    }

    @Test
    fun contentFingerprintIgnoresTimestampButDetectsContentChanges() {
        val pkg = "io.github.xtratter.appshelf"
        val links = mapOf(pkg to LinkEntry(1000L, listOf(Link("https://github.com/Xtratter/appshelf"))))
        val reviews = ReviewBook(mapOf(pkg to NoteEntry(1000L, "keep")), mapOf(pkg to RateEntry(1000L, 4)))
        val snap1 = Snapshot(ts("2026-10-20 10:00:00"), "Pixel 8 · Android 15", sampleApps, links, reviews = reviews)
        val snap2 = snap1.copy(created = ts("2026-10-21 21:00:00"))
        val snapAppChanged = snap1.copy(apps = sampleApps.dropLast(1))
        val snapNoteChanged = snap1.copy(reviews = reviews.copy(notes = mapOf(pkg to NoteEntry(1000L, "updated"))))
        val snapRateChanged = snap1.copy(reviews = reviews.copy(rates = mapOf(pkg to RateEntry(1000L, 5))))
        val snapFavorite = snap1.copy(reviews = reviews.copy(favorites = mapOf(pkg to FavoriteEntry(1000L, true))))

        assertEquals(LocalBackup.contentFingerprint(snap1), LocalBackup.contentFingerprint(snap2))
        assertNotEquals(LocalBackup.contentFingerprint(snap1), LocalBackup.contentFingerprint(snapAppChanged))
        assertNotEquals(LocalBackup.contentFingerprint(snap1), LocalBackup.contentFingerprint(snapNoteChanged))
        assertNotEquals(LocalBackup.contentFingerprint(snap1), LocalBackup.contentFingerprint(snapRateChanged))
        assertNotEquals(LocalBackup.contentFingerprint(snap1), LocalBackup.contentFingerprint(snapFavorite))
    }

    @Test
    fun shouldSkipLaunchSaveOnlyDeduplicatesVersionedFolders() {
        fun skip(t: LocalBackup.Target = LocalBackup.Target.FOLDER, keep: Int = 10, hash: String = "abc", last: String = "abc", ok: Boolean = true) =
            LocalBackup.shouldSkipLaunchSave(t, keep, hash, last, ok)
        assertTrue(skip())
        assertFalse(skip(hash = "def"))
        assertFalse(skip(last = ""))
        assertFalse(skip(keep = 1))
        assertFalse(skip(t = LocalBackup.Target.FILE))
        assertFalse("the last run failed", skip(ok = false))
    }

    @Test
    fun onlySystemStorageHasPathIds() {
        assertTrue(LocalBackup.hasPathIds("com.android.externalstorage.documents"))
        for (a in listOf("com.android.providers.downloads.documents", "org.nextcloud.documents", "", null)) assertFalse(LocalBackup.hasPathIds(a))
    }

    @Test
    fun shouldRetryOnlyTransientIoErrors() {
        assertTrue(LocalBackup.shouldRetry(IOException("disk busy")))
        assertFalse(LocalBackup.shouldRetry(FileNotFoundException("gone")))
        assertFalse(LocalBackup.shouldRetry(SecurityException("revoked")))
        assertFalse(LocalBackup.shouldRetry(IllegalStateException("no target")))
        assertFalse(LocalBackup.shouldRetry(IllegalArgumentException("bad uri")))
    }

    @Test
    fun aFolderOfAnotherAppThatIsNotFoundIsTriedAgain() {
        assertTrue("the phone may be offline", LocalBackup.shouldRetry(FileNotFoundException("gone"), elsewhere = true))
        assertFalse(LocalBackup.shouldRetry(SecurityException("revoked"), elsewhere = true))
        for (a in listOf("com.android.externalstorage.documents", "com.android.providers.downloads.documents", null)) assertFalse(LocalBackup.isElsewhere(a))
        for (a in listOf("com.chiller3.rsaf.documents", "org.nextcloud.documents", "com.google.android.apps.docs.storage")) assertTrue(LocalBackup.isElsewhere(a))
    }

    @Test
    fun sharingThatStoppedIsToldAtOnceOrAfterADay() {
        val now = ts("2026-10-20 22:00:00"); val day = 24 * 60 * 60 * 1000L
        fun since(e: Throwable, elsewhere: Boolean = false, before: Long = 0) = LocalBackup.sharingFailed(e, elsewhere, before, now)
        for (e in listOf(SecurityException("revoked"), FileNotFoundException("gone"))) assertTrue(LocalBackup.tellsSharing(since(e), now))
        for (s in listOf(since(FileNotFoundException("offline"), elsewhere = true), since(IOException("still loading")), since(IllegalArgumentException("just replaced")))) {
            assertEquals(now, s)
            assertFalse(LocalBackup.tellsSharing(s, now + day))
            assertTrue(LocalBackup.tellsSharing(s, now + day + 1))
        }
        assertEquals("the first failure counts", now - day, since(IOException("again"), before = now - day))
        assertEquals("the permission is back, but not the network", now, since(IOException("offline"), before = LocalBackup.LASTING))
        assertFalse(LocalBackup.tellsSharing(0, now))
    }

    @Test
    fun aPlaceThatFailsForADayIsOnlyTriedAtTheScheduledTimes() {
        val now = ts("2026-10-20 22:00:00"); val day = 24 * 60 * 60 * 1000L
        assertFalse("it works", LocalBackup.givesUp(0, now))
        assertFalse(LocalBackup.givesUp(now - day, now))
        assertTrue(LocalBackup.givesUp(now - day - 1, now))
    }

    @Test
    fun olderListsOfARenamedPhoneStayItsOwn() {
        val renamed = ts("2026-10-20 22:00:00")
        val former = mapOf("Pixel 8" to renamed, "Anna" to renamed + 5)
        assertEquals("Anna", LocalBackup.owner("Pixel 8", renamed - 1, "Anna", former))
        assertEquals("since then the name is another phone's", "Pixel 8", LocalBackup.owner("Pixel 8", renamed + 1, "Anna", former))
        assertEquals("POCO F3", LocalBackup.owner("POCO F3", 0, "Anna", former))
        assertEquals("Anna", LocalBackup.owner("Anna", renamed + 9, "Anna", former))
    }

    @Test
    fun aSecondPhoneWithTheSameNameIsNoticed() {
        fun v(at: String) = LocalBackup.targetFileName(base, 10, ts(at), tz)
        val mine = listOf(v("2026-10-18 21:00:00"), v("2026-10-19 21:00:00"))
        assertFalse(LocalBackup.clash(mine, base, mine[1]))
        assertTrue(LocalBackup.clash(mine + v("2026-10-20 09:00:00"), base, mine[1]))
        assertFalse("another name", LocalBackup.clash(mine + LocalBackup.targetFileName(LocalBackup.baseName("Pixel 8 Pro"), 10, ts("2026-10-20 09:00:00"), tz), base, mine[1]))
        assertFalse("nothing saved yet", LocalBackup.clash(mine, base, ""))
        assertFalse("links and settings are no versions", LocalBackup.clash(mine + listOf("links.json", "AppShelf-settings-Pixel 8.json"), base, mine[1]))
    }

    @Test
    fun isDueCatchUpEvaluatesEnabledNextAndPending() {
        val now = ts("2026-10-20 22:00:00")
        val past = ts("2026-10-20 21:00:00")
        val future = ts("2026-10-21 21:00:00")

        assertFalse(LocalBackup.isDueCatchUp(enabled = false, nextMs = past, pending = true, nowMs = now))
        assertTrue(LocalBackup.isDueCatchUp(enabled = true, nextMs = past, pending = false, nowMs = now))
        assertTrue(LocalBackup.isDueCatchUp(enabled = true, nextMs = now, pending = false, nowMs = now))
        assertFalse(LocalBackup.isDueCatchUp(enabled = true, nextMs = future, pending = false, nowMs = now))
        assertTrue(LocalBackup.isDueCatchUp(enabled = true, nextMs = future, pending = true, nowMs = now))
        assertFalse(LocalBackup.isDueCatchUp(enabled = true, nextMs = 0L, pending = false, nowMs = now))
    }

    @Test
    fun nextPendingAfterRunClearsOnSuccessAndNonRetryableErrors() {
        assertFalse(LocalBackup.nextPendingAfterRun(wasPending = true, ok = true, retry = false))
        assertFalse(LocalBackup.nextPendingAfterRun(wasPending = true, ok = false, retry = false))
        assertTrue(LocalBackup.nextPendingAfterRun(wasPending = true, ok = false, retry = true))
        assertFalse(LocalBackup.nextPendingAfterRun(wasPending = false, ok = false, retry = true))
    }

    @Test
    fun formatFolderLabelHandlesSafTreeSegments() {
        assertEquals("Documents/AppShelf", LocalBackup.formatFolderLabel("primary:Documents/AppShelf"))
        assertEquals("Backups/Apps", LocalBackup.formatFolderLabel("1234-5678:Backups/Apps"))
        assertEquals("1234-5678", LocalBackup.formatFolderLabel("1234-5678:"))
        assertEquals("AppShelf", LocalBackup.formatFolderLabel("AppShelf"))
        assertEquals("", LocalBackup.formatFolderLabel(""))
        assertEquals("", LocalBackup.formatFolderLabel(null))
    }

    @Test
    fun hasPersistedWritePermissionRequiresMatchingUriAndWriteFlag() {
        val uri = "content://com.android.externalstorage.documents/tree/primary%3AAppShelf"
        assertTrue(LocalBackup.hasPersistedWritePermission(listOf(uri to true), uri))
        assertFalse(LocalBackup.hasPersistedWritePermission(listOf(uri to false), uri))
        assertFalse(LocalBackup.hasPersistedWritePermission(listOf("content://other" to true), uri))
        assertFalse(LocalBackup.hasPersistedWritePermission(emptyList(), uri))
        assertFalse(LocalBackup.hasPersistedWritePermission(listOf("" to true), ""))
    }

    @Test
    fun resolveTargetAndOnLaunchPreserveLegacyAutosaveCompatibility() {
        val fileUri = "content://provider/doc/1"
        val folderUri = "content://provider/tree/2"

        // Explicit selections
        assertEquals(LocalBackup.Target.FOLDER, LocalBackup.resolveTarget("FOLDER", "", folderUri))
        assertNull(LocalBackup.resolveTarget("FOLDER", fileUri, ""))
        assertEquals(LocalBackup.Target.FILE, LocalBackup.resolveTarget("FILE", fileUri, ""))
        assertNull(LocalBackup.resolveTarget("FILE", "", folderUri))

        // Legacy upgrade: localTarget empty, autosaveUri already set
        assertEquals(LocalBackup.Target.FILE, LocalBackup.resolveTarget("", fileUri, ""))
        assertNull(LocalBackup.resolveTarget("", "", ""))

        // Legacy on-launch default: true when upgrading with autosaveUri, false for new users or explicit false
        assertTrue(LocalBackup.resolveOnLaunch(hasExplicitPref = false, storedValue = false, fileUri = fileUri))
        assertFalse(LocalBackup.resolveOnLaunch(hasExplicitPref = false, storedValue = false, fileUri = ""))
        assertFalse(LocalBackup.resolveOnLaunch(hasExplicitPref = true, storedValue = false, fileUri = fileUri))
        assertTrue(LocalBackup.resolveOnLaunch(hasExplicitPref = true, storedValue = true, fileUri = ""))
    }

    @Test
    fun deviceLocalAndRuntimeKeysAreExcludedFromSettingsExport() {
        val notExported = Prefs.NOT_EXPORTED
        for (k in listOf("autosave_uri", "local_folder_uri", "local_target", "local_on_launch", "local_share", "local_next", "local_last", "local_ok", "local_msg", "local_pending", "local_last_hash",
            "local_last_doc", "local_launch_at", "local_launch_doc", "local_installed", "local_before", "local_links_bad", "dav_links_bad", "local_share_since", "local_share_msg", "local_share_dirty", "local_share_synced",
            "local_name", "local_names", "local_last_file", "local_last_created", "local_last_sum", "local_last_size", "local_clash", "local_failing", "dav_known", "dav_before")) {
            assertTrue("Expected $k in NOT_EXPORTED", k in notExported)
        }
        for (k in listOf("local_keep", "local_repeat", "local_days", "local_every", "local_hour", "local_minute", "local_anchor")) {
            assertFalse("Expected $k to be exported", k in notExported)
        }
    }
}
