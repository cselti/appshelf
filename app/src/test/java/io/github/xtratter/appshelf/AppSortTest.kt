package io.github.xtratter.appshelf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

class AppSortTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private fun at(s: String): Long = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).apply { timeZone = utc }.parse(s)!!.time
    private fun app(name: String, installed: Long = 0, updated: Long = 0, size: Long = 0) =
        AppInfo(name, name, firstInstall = installed, lastUpdate = updated, size = size)
    private fun names(apps: List<AppInfo>, order: AppOrder) = AppSort.sorted(ListFile.sorted(apps), order).joinToString("") { it.label }
    private fun headings(apps: List<AppInfo>, order: AppOrder, locale: Locale = Locale.ENGLISH, zone: TimeZone = utc) =
        AppSort.headings(apps, order, "?", locale, zone)

    @Test fun largestValueFirst() {
        val apps = listOf(app("c", 1, 9, 5), app("b", 3, 3, 6), app("a", 2, 4, 7))
        assertEquals("abc", names(apps, AppOrder.NAME))
        assertEquals("bac", names(apps, AppOrder.INSTALLED))
        assertEquals("cab", names(apps, AppOrder.UPDATED))
        assertEquals("abc", names(apps, AppOrder.SIZE))
    }

    @Test fun equalValuesStayByName() {
        val apps = listOf(app("d", 5, 5, 5), app("B", 5, 5, 5), app("a", 1, 1, 1), app("c", 5, 5, 5))
        for (o in listOf(AppOrder.INSTALLED, AppOrder.UPDATED, AppOrder.SIZE)) assertEquals(o.name, "Bcda", names(apps, o))
    }

    @Test fun appsWithoutValueComeLastByName() {
        // a date before 1970 is as unknown as none
        val apps = listOf(app("d"), app("b", -5, -5), app("c"), app("z", 1, 1, 1))
        for (o in listOf(AppOrder.INSTALLED, AppOrder.UPDATED, AppOrder.SIZE)) assertEquals(o.name, "zbcd", names(apps, o))
    }

    @Test fun byNameTheListStaysAsItIs() {
        val byName = listOf(app("a"), app("b"))
        assertSame(byName, AppSort.sorted(byName, AppOrder.NAME))
    }

    @Test fun reversedOrdersKeepUnknownLastAndEqualByName() {
        val apps = listOf(app("d"), app("b", 5, 5, 5), app("a", 5, 5, 5), app("c", 1, 1, 1), app("e", 9, 9, 9), app("f"))
        fun reversed(o: AppOrder) = AppSort.sorted(ListFile.sorted(apps), o, reversed = true)
        assertEquals("fedcba", reversed(AppOrder.NAME).joinToString("") { it.label })
        for (o in listOf(AppOrder.INSTALLED, AppOrder.UPDATED, AppOrder.SIZE))
            assertEquals(o.name, "cabedf", reversed(o).joinToString("") { it.label })
        val dated = listOf(app("a"), app("b", at("2026-12-05 10:00")), app("c", at("2026-05-05 10:00")))
        assertEquals(listOf("May 2026", "December 2026", "?"), headings(AppSort.sorted(dated, AppOrder.INSTALLED, true), AppOrder.INSTALLED))
        assertEquals(listOf("C", "B", "A"), headings(AppSort.sorted(dated, AppOrder.NAME, true), AppOrder.NAME))
    }

    @Test fun lettersAboveNamesAndNothingAboveSizes() {
        val apps = listOf(app("4PDA"), app("7-Zip"), app("Alpha"), app("aurora"), app("Beta"))
        assertEquals(listOf("#", null, "A", null, "B"), headings(apps, AppOrder.NAME))
        assertEquals(listOf(null, null, null, null, null), headings(apps, AppOrder.SIZE))
        assertEquals(emptyList<String?>(), headings(emptyList(), AppOrder.INSTALLED))
    }

    @Test fun monthsAboveDates() {
        val apps = listOf(app("a", at("2026-12-31 23:00")), app("b", at("2026-12-01 00:00")), app("c", at("2026-05-02 10:00")),
            app("d", at("2025-05-02 10:00")), app("e"), app("f"))
        assertEquals(listOf("December 2026", null, "May 2026", "May 2025", "?", null), headings(apps, AppOrder.INSTALLED))
        // the month of the phone's time zone, as in the dates of the rows
        assertEquals(listOf("January 2027", "December 2026", "May 2026", "May 2025", "?", null),
            headings(apps, AppOrder.INSTALLED, zone = TimeZone.getTimeZone("GMT+3")))
        assertEquals(listOf("?", null, null, null, null, null), headings(apps, AppOrder.UPDATED))
    }

    @Test fun russianMonthsAsOnACalendar() {
        val apps = listOf(app("a", updated = at("2026-12-05 10:00")), app("b", updated = at("2026-05-05 10:00")))
        assertEquals(listOf("Декабрь 2026", "Май 2026"), headings(apps, AppOrder.UPDATED, Locale("ru")))
    }

    @Test fun savedListsOfferOnlyWhatTheyHave() {
        val apps = listOf(app("a", at("2026-05-02 10:00"), at("2026-06-02 10:00"), 5), app("b"))
        fun offered(f: Format) = AppSort.offered(ListFile.read(ListFile.write(Snapshot(1, "phone", apps), f)).apps)
        assertEquals("only uninstalled apps have the date of the uninstall", AppOrder.entries - AppOrder.UNINSTALLED, AppSort.offered(apps))
        assertEquals(listOf(AppOrder.NAME, AppOrder.INSTALLED, AppOrder.UPDATED), offered(Format.JSON))
        assertEquals(listOf(AppOrder.NAME, AppOrder.INSTALLED), offered(Format.CSV))
        assertEquals(listOf(AppOrder.NAME), AppSort.offered(ListFile.read("package\norg.a\norg.b\n").apps))
        assertEquals(listOf(AppOrder.NAME), AppSort.offered(emptyList()))
    }

    @Test fun uninstalledAppsHaveAnOrderOfTheirOwn() {
        val apps = listOf(app("a").copy(uninstalled = at("2026-11-02 10:00")), app("b").copy(uninstalled = at("2026-12-02 10:00"), noticed = true),
            app("c", at("2026-05-02 10:00")).copy(uninstalled = at("2026-12-02 10:00")))
        assertEquals("bca", names(apps, AppOrder.UNINSTALLED))
        assertEquals(listOf(AppOrder.NAME, AppOrder.INSTALLED, AppOrder.UNINSTALLED), AppSort.offered(apps))
        assertEquals(listOf("December 2026", null, "November 2026"), headings(AppSort.sorted(apps, AppOrder.UNINSTALLED), AppOrder.UNINSTALLED))
        val odd = AppInfo("a", "a", uninstalled = 5, noticed = true, archived = true)
        for (f in Format.entries) assertEquals("nothing of it gets into a file", ListFile.write(Snapshot(1, "phone", listOf(AppInfo("a", "a"))), f), ListFile.write(Snapshot(1, "phone", listOf(odd)), f))
    }
}
