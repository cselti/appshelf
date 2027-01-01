package io.github.xtratter.appshelf

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

// The orders and the way of sorting come from Zero Apps (https://github.com/AbsoluteXYZero/ZeroApps, GPL-3.0-or-later),
// which is based on AppShelf. Added here: the headings, apps without a value, and which orders a list can have.

/**
 * Order of the app list on the screen: [title] in the window «Sort by», or [reversed] if the order is reversed; [chip] on the chip that opens it;
 * [spoken] before the value where TalkBack reads it: not «Installed», which would sound like the state of the app.
 */
enum class AppOrder(val title: Int, val reversed: Int, val chip: Int, val spoken: Int) {
    NAME(R.string.so_name, R.string.so_name_rev, R.string.so_name_chip, R.string.so_name_chip),
    INSTALLED(R.string.so_installed, R.string.so_installed_rev, R.string.d_installed, R.string.so_installed_on),
    UPDATED(R.string.so_updated, R.string.so_updated_rev, R.string.d_updated, R.string.so_updated_on),
    SIZE(R.string.so_size, R.string.so_size_rev, R.string.so_size_chip, R.string.d_size),
    /** Only for the uninstalled apps: no other list has this date. */
    UNINSTALLED(R.string.so_uninstalled, R.string.so_uninstalled_rev, R.string.so_uninstalled_on, R.string.so_uninstalled_on);

    /** What the list is sorted by, the largest first: a date or a size; 0 — not known, and always for the name. */
    fun of(a: AppInfo): Long = when (this) {
        NAME -> 0
        INSTALLED -> a.firstInstall
        UPDATED -> a.lastUpdate
        SIZE -> a.size
        UNINSTALLED -> a.uninstalled
    }.coerceAtLeast(0)
}

/**
 * Orders of the app list on the screen and the headings in it. Whatever is saved, shared, updated or installed stays sorted by
 * name ([ListFile.sorted]). No Android dependencies, covered by unit tests.
 */
object AppSort {
    /** The orders that make sense for [apps]: by name, and those that at least one app has a value for. A saved list has no sizes, a CSV no updates. */
    fun offered(apps: List<AppInfo>): List<AppOrder> = AppOrder.entries.filter { o -> o == AppOrder.NAME || apps.any { o.of(it) > 0 } }

    /**
     * Apps already sorted [byName] in another [order], or in the same one [reversed]: from Z to A, the oldest or the smallest first.
     * Those with the same value stay by name and those without one come last, also in a reversed order.
     */
    fun sorted(byName: List<AppInfo>, order: AppOrder, reversed: Boolean = false): List<AppInfo> {
        if (order == AppOrder.NAME) return if (reversed) byName.reversed() else byName
        val (known, unknown) = byName.partition { order.of(it) > 0 }
        return (if (reversed) known.sortedBy { order.of(it) } else known.sortedByDescending { order.of(it) }) + unknown   // stable sorts
    }

    /**
     * The heading above each of the [apps], which are in this [order]; null — the app belongs to the group of the one before it.
     * Letters for names, months for dates ([unknown] for apps without one), nothing for sizes.
     */
    fun headings(apps: List<AppInfo>, order: AppOrder, unknown: String, locale: Locale = Locale.getDefault(),
                 zone: TimeZone = TimeZone.getDefault()): List<String?> {
        // LLLL and not MMMM: a month on its own has another form than in a date, «декабрь» and not «декабря»
        val month = SimpleDateFormat("LLLL yyyy", locale).apply { timeZone = zone }
        fun heading(a: AppInfo): String? = when (order) {
            AppOrder.NAME -> ListFile.section(a.label)
            AppOrder.SIZE -> null
            else -> order.of(a).let { ms -> if (ms == 0L) unknown else month.format(Date(ms)).replaceFirstChar { it.titlecase(locale) } }
        }
        var last: String? = null
        return apps.map { a -> heading(a).takeIf { it != last }?.also { last = it } }
    }
}
