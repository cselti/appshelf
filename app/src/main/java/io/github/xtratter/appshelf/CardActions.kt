package io.github.xtratter.appshelf

/** What can be done with an app from its card. */
enum class CardAction { UPDATE, INSTALL_LINK, INSTALL_BACKUP, INSTALL_STORE, OPEN, FAVORITE, LEAVE_OUT, PUT_BACK, INFO, STORE, HISTORY, COPY, UNINSTALL, FORGET, RECALL }

/** The buttons of an app card from top to bottom: the wide [main] one, the [icons] side by side and the [lines]. */
data class CardButtons(val main: CardAction?, val icons: List<CardAction>, val lines: List<CardAction>)

/**
 * Which buttons an app card has, in which form and order. No Android dependencies, covered by unit tests. The history has a button only
 * if it has no place beside the dates of the card (history).
 */
object CardActions {
    /**
     * An app on this phone. [ownList] — its card is from the list of this phone, not from an opened one; [launchable] — it has
     * a screen to open; [update] — there is a newer version on GitHub. What AppShelf itself does comes first and the dangerous
     * action last. Android does not uninstall [system] apps, and AppShelf ([self]) does not offer to remove itself.
     */
    fun installed(ownList: Boolean, launchable: Boolean, leftOut: Boolean, update: Boolean, system: Boolean, self: Boolean, history: Boolean) = CardButtons(
        main = CardAction.UPDATE.takeIf { update },
        icons = listOfNotNull(
            CardAction.OPEN.takeIf { launchable },
            CardAction.FAVORITE,
            (if (leftOut) CardAction.PUT_BACK else CardAction.LEAVE_OUT).takeIf { ownList },
            CardAction.INFO,
            CardAction.STORE,
        ),
        lines = listOfNotNull(CardAction.HISTORY.takeIf { history }, CardAction.COPY, CardAction.UNINSTALL.takeIf { !system && !self }),
    )

    /**
     * An app of an opened list or from the history that this phone does not have: the ways to install it. The main one is a [link], the user's own
     * or from the catalog; then an APK [backup], unless it is outdated (not [fresh]); otherwise the store. It can be a favourite
     * like any other app. The last one is for an app that was uninstalled and the app list may show ([gone]): forget it or, if it is
     * [forgotten], show it there again.
     */
    fun missing(link: Boolean, backup: Boolean, fresh: Boolean, history: Boolean, gone: Boolean = false, forgotten: Boolean = false): CardButtons {
        val ways = listOfNotNull(
            CardAction.INSTALL_LINK.takeIf { link },
            CardAction.INSTALL_BACKUP.takeIf { backup },
            CardAction.INSTALL_STORE,
        )
        val main = when {
            link -> CardAction.INSTALL_LINK
            backup && fresh -> CardAction.INSTALL_BACKUP
            else -> CardAction.INSTALL_STORE
        }
        return CardButtons(main, emptyList(), ways - main + listOfNotNull(CardAction.FAVORITE, CardAction.HISTORY.takeIf { history }, CardAction.COPY,
            (if (forgotten) CardAction.RECALL else CardAction.FORGET).takeIf { gone }))
    }
}
