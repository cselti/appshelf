package io.github.xtratter.appshelf

/**
 * Кэши для перерисовки списка: render() вызывается на каждый символ поиска и каждое нажатие на фильтр,
 * поэтому сортировка, строки для поиска и проверки «есть обновление / нет ссылки» не должны считаться заново.
 */
internal class ListModel {
    private var base: List<AppInfo>? = null
    private var byName: List<AppInfo> = emptyList()
    private var sorted: List<AppInfo> = emptyList()
    private val haystack = HashMap<String, String>()

    /** The orders that the list has values for, and the one of them that it is in now. */
    var orders = listOf(AppOrder.NAME); private set
    var order = AppOrder.NAME; private set
    var reversed = false; private set

    /**
     * [apps] in the order that is [wanted], maybe [reversed], or by name if the list has no values for it. The result is kept for the same list (the
     * same object) and order. A list that is filtered afterwards stays sorted, so the filters need no sorting.
     */
    fun sorted(apps: List<AppInfo>, wanted: AppOrder = AppOrder.NAME, reversed: Boolean = false): List<AppInfo> {
        val other = apps !== base
        if (other) {
            byName = ListFile.sorted(apps)
            orders = AppSort.offered(apps)
            base = apps
            haystack.clear()
        }
        val now = if (wanted in orders) wanted else AppOrder.NAME
        if (other || now != order || reversed != this.reversed) sorted = AppSort.sorted(byName, now, reversed)
        order = now
        this.reversed = reversed
        return sorted
    }

    /** Подходит ли [a] под запрос [q] (уже в нижнем регистре): название, пакет или заметка ([note] — лениво). */
    fun matches(a: AppInfo, q: String, note: () -> String): Boolean {
        val h = haystack.getOrPut(a.pkg) { a.label.lowercase() + "\u0000" + a.pkg.lowercase() }
        return q in h || q in note().lowercase()
    }
}

/** Результаты проверок для одной перерисовки: каждое приложение проверяется не больше одного раза. */
internal class RenderMemo(
    private val update: (AppInfo) -> Updates.Release?,
    private val noLink: (AppInfo) -> Boolean,
) {
    private val upd = HashMap<String, Updates.Release?>()
    private val link = HashMap<String, Boolean>()

    fun update(a: AppInfo): Updates.Release? {
        if (!upd.containsKey(a.pkg)) upd[a.pkg] = update.invoke(a)
        return upd[a.pkg]
    }

    fun needsLink(a: AppInfo): Boolean = a.source == Source.APK && link.getOrPut(a.pkg) { noLink(a) }
}
