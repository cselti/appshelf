package io.github.xtratter.appshelf

import io.github.xtratter.appshelf.CardAction.*
import org.junit.Assert.assertEquals
import org.junit.Test

class CardActionsTest {
    private fun installed(ownList: Boolean = true, launchable: Boolean = true, leftOut: Boolean = false, update: Boolean = false,
                          system: Boolean = false, self: Boolean = false, history: Boolean = false) =
        CardActions.installed(ownList, launchable, leftOut, update, system, self, history)

    @Test fun ownActionsFirstAndTheDangerousOneLast() {
        assertEquals(CardButtons(null, listOf(OPEN, FAVORITE, LEAVE_OUT, INFO, STORE), listOf(COPY, UNINSTALL)), installed())
        assertEquals(listOf(OPEN, FAVORITE, PUT_BACK, INFO, STORE), installed(leftOut = true).icons)
    }

    @Test fun anUpdateIsTheMainButtonAndChangesNothingElse() {
        assertEquals(installed().copy(main = UPDATE), installed(update = true))
    }

    @Test fun onlyWhatIsPossible() {
        assertEquals(listOf(FAVORITE, LEAVE_OUT, INFO, STORE), installed(launchable = false).icons)
        assertEquals(listOf(COPY), installed(system = true).lines)   // Android does not uninstall system apps
        assertEquals(listOf(COPY), installed(self = true).lines)
        // what goes into the saved list is about this phone, not about an opened list
        assertEquals(listOf(OPEN, FAVORITE, INFO, STORE), installed(ownList = false).icons)
        assertEquals(listOf(OPEN, FAVORITE, INFO, STORE), installed(ownList = false, leftOut = true).icons)
    }

    @Test fun theHistoryIsALineOnlyIfItHasNoPlaceBesideTheDates() {
        assertEquals(listOf(HISTORY, COPY, UNINSTALL), installed(history = true).lines)
        assertEquals(installed().icons, installed(history = true).icons)
        assertEquals(listOf(FAVORITE, HISTORY, COPY), CardActions.missing(link = false, backup = false, fresh = false, history = true).lines)
    }

    @Test fun aMissingAppIsInstalledFromTheBestSource() {
        fun buttons(main: CardAction, vararg lines: CardAction) = CardButtons(main, emptyList(), lines.toList())
        assertEquals(buttons(INSTALL_STORE, FAVORITE, COPY), CardActions.missing(link = false, backup = false, fresh = false, history = false))
        assertEquals(buttons(INSTALL_LINK, INSTALL_STORE, FAVORITE, COPY), CardActions.missing(link = true, backup = false, fresh = false, history = false))
        assertEquals(buttons(INSTALL_BACKUP, INSTALL_STORE, FAVORITE, COPY), CardActions.missing(link = false, backup = true, fresh = true, history = false))
        assertEquals(buttons(INSTALL_LINK, INSTALL_BACKUP, INSTALL_STORE, FAVORITE, COPY), CardActions.missing(link = true, backup = true, fresh = true, history = false))
        // an outdated copy is offered, but not first
        assertEquals(buttons(INSTALL_STORE, INSTALL_BACKUP, FAVORITE, COPY), CardActions.missing(link = false, backup = true, fresh = false, history = false))
    }

    @Test fun anUninstalledAppCanBeForgottenAndShownAgain() {
        fun missing(gone: Boolean, forgotten: Boolean) = CardActions.missing(link = false, backup = false, fresh = false, history = true, gone = gone, forgotten = forgotten)
        assertEquals(listOf(FAVORITE, HISTORY, COPY, FORGET), missing(gone = true, forgotten = false).lines)
        assertEquals(listOf(FAVORITE, HISTORY, COPY, RECALL), missing(gone = true, forgotten = true).lines)
        // a missing app of an opened list, or the uninstalled apps are switched off
        assertEquals(listOf(FAVORITE, HISTORY, COPY), missing(gone = false, forgotten = true).lines)
    }
}
