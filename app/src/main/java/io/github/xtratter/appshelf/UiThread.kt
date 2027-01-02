package io.github.xtratter.appshelf

/** Вернуться в главный поток; если экран за это время закрылся (поворот, выход) — ничего не делать: ни окон, ни тостов на мёртвом экране. */
internal fun MainActivity.ui(block: () -> Unit) = runOnUiThread { if (!isDestroyed) block() }

/** Экран, на котором можно показывать окна: [a], если он жив, иначе открытый сейчас (после поворота это уже новый экземпляр); null — экрана нет. */
internal fun liveHost(a: MainActivity): MainActivity? =
    a.takeIf { !it.isDestroyed } ?: MainActivity.current?.get()?.takeIf { !it.isDestroyed }

/**
 * The sync has changed links, notes, ratings or favourites: draw the list again, if there is a screen. Posted: the sync starts while the screen
 * opens and may be done before it is the current one.
 */
internal fun refreshList() {
    android.os.Handler(android.os.Looper.getMainLooper()).post { MainActivity.current?.get()?.refresh() }
}

/** Something that the main screen or an open page tells about was changed, maybe in the background: draw it again, if there is a screen. */
internal fun refreshScreen() {
    MainActivity.current?.get()?.let { a -> a.ui { a.refreshSummary() } }
}
