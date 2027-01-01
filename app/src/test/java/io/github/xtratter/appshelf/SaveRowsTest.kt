package io.github.xtratter.appshelf

import io.github.xtratter.appshelf.SaveButton.*
import io.github.xtratter.appshelf.SaveItem.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SaveRowsTest {
    private fun row(s: SaveState, item: SaveItem) = SaveRows.save(s).single { it.item == item }

    @Test fun aNewPhoneShowsEveryPlaceAndOffersToSetItUp() {
        assertEquals(listOf(
            SaveRow(WEBDAV, SaveLine.Off, SET_UP),
            SaveRow(LOCAL, SaveLine.Off, SET_UP),
            SaveRow(APK, SaveLine.Off, SET_UP),
            SaveRow(SETTINGS, SaveLine.Never, OPEN),
        ), SaveRows.save(SaveState()))
    }

    @Test fun theOrderIsTheSameWhenEverythingIsSetUp() {
        val rows = SaveRows.save(SaveState(server = true, sync = "next Fri" to false, localTarget = true, localOnLaunch = true,
            apkDest = true, apkAt = 5, apkCount = 12, settingsAt = 7, links = 3))
        assertEquals(listOf(WEBDAV, LOCAL, APK, SETTINGS, LINKS), rows.map { it.item })
        assertEquals(listOf(NOW, NOW, NOW, OPEN, OPEN), rows.map { it.button })
        assertTrue(rows.none { it.warn })
    }

    @Test fun theServerSaysWhatItsScheduleDoes() {
        assertEquals(SaveRow(WEBDAV, SaveLine.Manual, NOW), row(SaveState(server = true), WEBDAV))
        assertEquals(SaveRow(WEBDAV, SaveLine.Status("next Fri"), NOW), row(SaveState(server = true, sync = "next Fri" to false), WEBDAV))
        assertEquals(SaveRow(WEBDAV, SaveLine.Status("failed"), NOW, warn = true), row(SaveState(server = true, sync = "failed" to true), WEBDAV))
    }

    @Test fun theLocalBackupSaysWhenItIsWritten() {
        assertEquals(SaveRow(LOCAL, SaveLine.Manual, NOW), row(SaveState(localTarget = true), LOCAL))
        assertEquals(SaveRow(LOCAL, SaveLine.OnLaunch, NOW), row(SaveState(localTarget = true, localOnLaunch = true), LOCAL))
        // the schedule says more than «on launch»
        assertEquals(SaveRow(LOCAL, SaveLine.Status("next Mon"), NOW),
            row(SaveState(localTarget = true, localOnLaunch = true, local = "next Mon" to false), LOCAL))
        assertEquals(SaveRow(LOCAL, SaveLine.Status("failed"), NOW, warn = true), row(SaveState(localTarget = true, local = "failed" to true), LOCAL))
    }

    @Test fun aScheduleWithoutAPlaceWarnsAndOffersToSetItUp() {
        // settings brought from another phone have the schedule, but not where to save
        assertEquals(SaveRow(LOCAL, SaveLine.Status("no folder"), SET_UP, warn = true), row(SaveState(local = "no folder" to true), LOCAL))
        // «on launch» alone does nothing without a place
        assertEquals(SaveRow(LOCAL, SaveLine.Off, SET_UP), row(SaveState(localOnLaunch = true), LOCAL))
    }

    @Test fun apkCopiesSayWhetherTheyWereMade() {
        assertEquals(SaveRow(APK, SaveLine.NoCopies, NOW), row(SaveState(apkDest = true), APK))
        assertEquals(SaveRow(APK, SaveLine.Copies(12, 5, true), NOW), row(SaveState(apkDest = true, apkAt = 5, apkCount = 12, apkHere = true), APK))
        // copies made before the place was taken away cannot be made again from here
        assertEquals(SaveRow(APK, SaveLine.Off, SET_UP), row(SaveState(apkAt = 5, apkCount = 12), APK))
    }

    @Test fun apkCopiesDoNotClaimToBeInAPlaceTheyWereNotMadeIn() {
        // the place was changed after the last run
        assertEquals(SaveRow(APK, SaveLine.Copies(12, 5, false), NOW), row(SaveState(apkDest = true, apkAt = 5, apkCount = 12, apkHere = false), APK))
        // made by a version that did not note the place
        assertEquals(SaveRow(APK, SaveLine.Copies(12, 5, null), NOW), row(SaveState(apkDest = true, apkAt = 5, apkCount = 12), APK))
    }

    @Test fun aResultIsShownUntilThereIsSomethingNewerToTell() {
        val manual = SaveRow(WEBDAV, SaveLine.Manual, NOW)
        val shown = SaveRows.current(SaveResult("Sent", true, run = 10), manual, run = 10)
        assertEquals(SaveResult("Sent", true, 10, manual), shown)
        assertEquals(shown, SaveRows.current(shown, manual, run = 10))   // drawn again
        assertNull(SaveRows.current(shown, manual, run = 11))   // a scheduled run came after it
        assertNull(SaveRows.current(shown, SaveRow(WEBDAV, SaveLine.Status("Next Fri"), NOW), run = 10))   // a schedule was set
        assertNull(SaveRows.current(shown, SaveRow(WEBDAV, SaveLine.Off, SET_UP), run = 10))   // turned off
        assertNull(SaveRows.current(SaveResult("Sent", true, run = 10), manual, run = 11))
        assertNull(SaveRows.current(null, manual, run = 10))
    }

    @Test fun settingsAndLinks() {
        assertEquals(SaveRow(SETTINGS, SaveLine.Saved(7), OPEN), row(SaveState(settingsAt = 7), SETTINGS))
        assertEquals(SaveRow(LINKS, SaveLine.Links(3), OPEN), row(SaveState(links = 3), LINKS))
        assertTrue(SaveRows.save(SaveState()).none { it.item == LINKS })
    }

    @Test fun theListIsKeptUpToDateOnlyByTheServerAndTheLocalBackup() {
        assertEquals(setOf(WEBDAV, LOCAL), SaveRows.AUTOMATIC)
    }

    @Test fun settingsComeBackFromAFileOrFromAPlaceThatIsSetUp() {
        val file = SaveRow(SETTINGS_FILE, SaveLine.Choose, OPEN)
        val folder = SaveRow(SETTINGS_FOLDER, SaveLine.Choose, OPEN)
        val server = SaveRow(SETTINGS_SERVER, SaveLine.Choose, OPEN)
        val setUp = SaveRow(SETTINGS_SERVER, SaveLine.NeedsServer, SET_UP)
        assertEquals(listOf(file, folder, server), SaveRows.restore(server = true, folder = true))
        assertEquals(listOf(file, server), SaveRows.restore(server = true, folder = false))
        assertEquals(listOf(file, folder, setUp), SaveRows.restore(server = false, folder = true))
        assertEquals(listOf(file, setUp), SaveRows.restore(server = false, folder = false))
    }

    @Test fun whichAppsGoIntoTheList() {
        assertEquals(SaveScope.ALL, SaveRows.scope(258, 258, byTags = false))
        assertEquals(SaveScope.SOME, SaveRows.scope(250, 258, byTags = false))
        assertEquals(SaveScope.TAGS, SaveRows.scope(12, 258, byTags = true))
        // all apps may have a ticked tag: it is still said that the tags make the list
        assertEquals(SaveScope.TAGS, SaveRows.scope(258, 258, byTags = true))
        assertEquals(SaveScope.EMPTY, SaveRows.scope(0, 258, byTags = false))
        assertEquals(SaveScope.EMPTY, SaveRows.scope(0, 258, byTags = true))
        assertEquals(SaveScope.EMPTY, SaveRows.scope(0, 0, byTags = false))
    }
}
