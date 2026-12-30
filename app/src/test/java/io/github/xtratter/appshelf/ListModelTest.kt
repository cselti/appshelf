package io.github.xtratter.appshelf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ListModelTest {
    private val apps = listOf(AppInfo("Zeta", "org.z"), AppInfo("alpha", "org.a"), AppInfo("Beta", "org.b"))

    @Test fun sortsOnceForSameList() {
        val m = ListModel()
        val first = m.sorted(apps)
        assertEquals(listOf("alpha", "Beta", "Zeta"), first.map { it.label })
        assertSame(first, m.sorted(apps))
        assertEquals(listOf("alpha", "Zeta"), m.sorted(apps.filter { it.label != "Beta" }).map { it.label })
    }

    @Test fun matchesLabelPackageAndNote() {
        val m = ListModel()
        val a = apps[1]
        assertTrue(m.matches(a, "alp", { "" }))
        assertTrue(m.matches(a, "org.a", { "" }))
        assertTrue(m.matches(a, "memo", { "My Memo" }))
        assertFalse(m.matches(a, "zzz", { "" }))
        assertFalse(m.matches(a, "alpha org", { "" }))
    }

    @Test fun memoAsksOncePerApp() {
        var n = 0
        val memo = RenderMemo({ n++; null }, { true })
        memo.update(apps[0]); memo.update(apps[0])
        assertEquals(1, n)
        assertFalse(memo.needsLink(apps[0]))   // не APK — ссылки не нужны
    }
}

class AppsReuseTest {
    private val tg = AppInfo("Telegram", "org.telegram", versionName = "10", versionCode = 100, installer = "com.android.vending", lastUpdate = 5)
    private val known = mapOf(tg.pkg to tg)

    @Test fun reusesUnchangedApp() {
        org.junit.Assert.assertSame(tg, Apps.reusable(known, "org.telegram", 5, 100))
    }

    @Test fun rereadsWhenUpdatedReinstalledOrNew() {
        org.junit.Assert.assertNull(Apps.reusable(known, "org.telegram", 6, 100))   // обновили
        org.junit.Assert.assertNull(Apps.reusable(known, "org.telegram", 5, 101))   // другая версия
        org.junit.Assert.assertNull(Apps.reusable(known, "org.new", 5, 100))        // нового в кэше нет
        org.junit.Assert.assertNull(Apps.reusable(emptyMap(), "org.telegram", 5, 100))
    }

    @Test fun unchangedAppGetsTheCategoryOfToday() {
        val game = Apps.withCategory(tg, Category.GAMES)
        assertEquals(tg.copy(category = Category.GAMES), game)
        org.junit.Assert.assertSame(game, Apps.withCategory(game, Category.GAMES))   // nothing new: the same entry
        assertEquals(tg, Apps.withCategory(game, null))                             // the store took it back
    }

    @Test fun cacheKeepsTheCategoryAndReadsAFileWithoutIt() {
        val game = tg.copy(category = Category.GAMES)
        assertEquals(game, Apps.fromRow(Apps.row(game)))
        assertEquals(tg, Apps.fromRow(Apps.row(tg)))
        // nine values, as a version before the category wrote them
        val old = org.json.JSONArray(Apps.row(game).toString()).apply { remove(9) }
        assertEquals(9, old.length())
        assertEquals(tg, Apps.fromRow(old))
    }
}

class AppsOriginTest {
    private val play = "com.android.vending"
    private val android = "com.google.android.packageinstaller"
    private val adb = "com.android.shell"

    /** The source of an app for which Android reports [installer] and [initiator]. */
    private fun source(installer: String, initiator: String, system: Boolean = false): Source =
        Apps.origin(installer, initiator).let { (by, from) -> Source.of(by, from, system) }

    @Test fun adbInstallIsAnApkFile() {
        assertEquals(adb to "", Apps.origin("", adb))   // Android names no installer for it
        assertEquals(Source.APK, source("", adb))
        // adb install -i: the installer that was named
        assertEquals(play to "", Apps.origin(play, adb))
        assertEquals(Source.PLAY, source(play, adb))
    }

    @Test fun keepsTheInitiatorOnlyIfItSaysMore() {
        assertEquals(play to "", Apps.origin(play, play))
        assertEquals(android to "", Apps.origin(android, android))
        assertEquals(android to "org.telegram.messenger", Apps.origin(android, "org.telegram.messenger"))
        assertEquals("" to "com.android.chrome", Apps.origin("", "com.android.chrome"))
    }

    @Test fun withoutAnyReportTheSourceStaysUnknown() {
        assertEquals("" to "", Apps.origin("", ""))
        assertEquals(Source.UNKNOWN, source("", ""))
        assertEquals(Source.PREINSTALLED, source("", "", system = true))
    }
}

class HistoryDifferTest {
    private fun app(label: String, pkg: String, name: String, code: Long = 0) = AppInfo(label, pkg, versionName = name, versionCode = code)

    @Test fun listsAppsWithDifferentVersionsOnly() {
        val here = listOf(app("Telegram", "tg", "10.9", 109), app("Zoom", "zm", "5.0", 50), app("Alpha", "al", "1.0", 10), app("Solo", "so", "1", 1))
        val there = listOf(app("Telegram", "tg", "11.2", 112), app("Zoom", "zm", "5.0", 50), app("Alpha", "al", "0.9", 9))
        val d = History.differ(here, there)
        assertEquals(listOf("al", "tg"), d.map { it.first.pkg })       // по алфавиту, без одинаковых и без «только здесь»
        assertEquals("11.2", d.last().second.versionName)
    }

    @Test fun fallsBackToVersionNameWhenCodeIsMissing() {
        val csv = listOf(app("App", "p", "2.0"))                       // из CSV — versionCode нет
        assertEquals(1, History.differ(listOf(app("App", "p", "1.0", 10)), csv).size)
        assertEquals(0, History.differ(listOf(app("App", "p", "2.0", 20)), csv).size)
        assertEquals(0, History.differ(listOf(app("App", "p", "", 0)), csv).size)   // версия неизвестна — не считаем отличием
    }
}
