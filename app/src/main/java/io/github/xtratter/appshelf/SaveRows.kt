package io.github.xtratter.appshelf

/** The rows of the pages «Save» and «Restore» below their main card. */
enum class SaveItem { WEBDAV, LOCAL, APK, SETTINGS, LINKS, SETTINGS_FILE, SETTINGS_FOLDER, SETTINGS_SERVER }

/**
 * What a row has at its end. [SET_UP]: the place is off, and the whole row leads to its settings. [NOW]: a button that does it
 * at once, beside the row, which leads to the settings. [OPEN]: the row only leads on.
 */
enum class SaveButton { SET_UP, NOW, OPEN }

/** What a row says under its title. The words are made on the screen. */
sealed class SaveLine {
    /** Not set up. */
    data object Off : SaveLine()
    /** What the schedule says: the next time, a run that is waiting, or why the last one failed. */
    data class Status(val text: String) : SaveLine()
    /** Set up, but done only when the user asks. */
    data object Manual : SaveLine()
    /** The local backup is written when the app opens. */
    data object OnLaunch : SaveLine()
    /** APK copies of [count] apps, made at [at]: in the place chosen now ([here]), in another one, or it is not known where (null). */
    data class Copies(val count: Int, val at: Long, val here: Boolean?) : SaveLine()
    /** A place for the APK copies is chosen, none are made yet. */
    data object NoCopies : SaveLine()
    data class Saved(val at: Long) : SaveLine()
    data object Never : SaveLine()
    /** The user's own links, for [count] apps. */
    data class Links(val count: Int) : SaveLine()
    /** Something of several is chosen next. */
    data object Choose : SaveLine()
    /** It needs the server, which is not set up on this phone. */
    data object NeedsServer : SaveLine()
}

/** A row: what it is about, its [line], in the colour of a warning if [warn], and its [button]. */
data class SaveRow(val item: SaveItem, val line: SaveLine, val button: SaveButton, val warn: Boolean = false)

/**
 * How the last action of a row ended, which the row says in place of its line: [text], and whether it went well. [run] is when the
 * place was last written to, at that moment; [row] is the row that the result was first shown in.
 */
data class SaveResult(val text: String, val ok: Boolean, val run: Long, val row: SaveRow? = null)

/**
 * What the page «Save» is made from. [sync] and [local] are the lines of the schedules with whether they tell of a problem, as on the
 * main screen; null — there is nothing to tell.
 */
data class SaveState(
    val server: Boolean = false,
    val sync: Pair<String, Boolean>? = null,
    val localTarget: Boolean = false,
    val local: Pair<String, Boolean>? = null,
    val localOnLaunch: Boolean = false,
    val apkDest: Boolean = false,
    val apkAt: Long = 0,
    val apkCount: Int = 0,
    /** Are the copies in the place chosen now? Null — made by a version that did not note where. */
    val apkHere: Boolean? = null,
    val settingsAt: Long = 0,
    val links: Int = 0,
)

/** Which apps the saved list is made of, for the line that says so. */
enum class SaveScope { EMPTY, TAGS, SOME, ALL }

/** Which rows the pages «Save» and «Restore» have, what they say and what can be done in them. No Android dependencies, covered by unit tests. */
object SaveRows {
    /** The places that keep the list up to date by themselves; the other rows are other things to save. */
    val AUTOMATIC = setOf(SaveItem.WEBDAV, SaveItem.LOCAL)

    /**
     * The rows of «Save». A place that is off is shown too, so that it can be found. A problem of a schedule comes before everything
     * else a row could say: a schedule brought from another phone has no folder here, and that row still offers to set it up.
     */
    fun save(s: SaveState): List<SaveRow> = listOfNotNull(
        when {
            s.sync != null -> SaveRow(SaveItem.WEBDAV, SaveLine.Status(s.sync.first), now(s.server), s.sync.second)
            s.server -> SaveRow(SaveItem.WEBDAV, SaveLine.Manual, SaveButton.NOW)
            else -> SaveRow(SaveItem.WEBDAV, SaveLine.Off, SaveButton.SET_UP)
        },
        when {
            s.local != null -> SaveRow(SaveItem.LOCAL, SaveLine.Status(s.local.first), now(s.localTarget), s.local.second)
            !s.localTarget -> SaveRow(SaveItem.LOCAL, SaveLine.Off, SaveButton.SET_UP)
            else -> SaveRow(SaveItem.LOCAL, if (s.localOnLaunch) SaveLine.OnLaunch else SaveLine.Manual, SaveButton.NOW)
        },
        when {
            !s.apkDest -> SaveRow(SaveItem.APK, SaveLine.Off, SaveButton.SET_UP)
            s.apkAt > 0 -> SaveRow(SaveItem.APK, SaveLine.Copies(s.apkCount, s.apkAt, s.apkHere), SaveButton.NOW)
            else -> SaveRow(SaveItem.APK, SaveLine.NoCopies, SaveButton.NOW)
        },
        SaveRow(SaveItem.SETTINGS, if (s.settingsAt > 0) SaveLine.Saved(s.settingsAt) else SaveLine.Never, SaveButton.OPEN),
        // the file is for the catalog, so without links of the user's own there is nothing to write
        SaveRow(SaveItem.LINKS, SaveLine.Links(s.links), SaveButton.OPEN).takeIf { s.links > 0 },
    )

    private fun now(setUp: Boolean) = if (setUp) SaveButton.NOW else SaveButton.SET_UP

    /**
     * The result that [row] still has to show, now that its place was last written to at [run]; null — none. It counts only until there
     * is something newer to tell: another run, or a row that says or offers something else, as after a change of the settings.
     */
    fun current(result: SaveResult?, row: SaveRow, run: Long): SaveResult? = when {
        result == null || result.run != run -> null
        result.row == null -> result.copy(row = row)
        else -> result.takeIf { it.row == row }
    }

    /**
     * The rows of «Restore» for the settings: a file can always be opened, the server only once it is set up here. The [folder] of the
     * local backup is there only if it is set up: on a new phone its files can be opened as files.
     */
    fun restore(server: Boolean, folder: Boolean): List<SaveRow> = listOfNotNull(
        SaveRow(SaveItem.SETTINGS_FILE, SaveLine.Choose, SaveButton.OPEN),
        SaveRow(SaveItem.SETTINGS_FOLDER, SaveLine.Choose, SaveButton.OPEN).takeIf { folder },
        if (server) SaveRow(SaveItem.SETTINGS_SERVER, SaveLine.Choose, SaveButton.OPEN)
        else SaveRow(SaveItem.SETTINGS_SERVER, SaveLine.NeedsServer, SaveButton.SET_UP),
    )

    /** [saved] of the [total] apps that can go into the list do; [byTags] — they are chosen by their tags. */
    fun scope(saved: Int, total: Int, byTags: Boolean): SaveScope = when {
        saved <= 0 -> SaveScope.EMPTY
        byTags -> SaveScope.TAGS
        saved < total -> SaveScope.SOME
        else -> SaveScope.ALL
    }
}
