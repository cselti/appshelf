package io.github.xtratter.appshelf

import org.junit.Assert.assertEquals
import org.junit.Test

class RestorePlanTest {
    private fun app(pkg: String, installer: String = "", initiator: String = "") = AppInfo(pkg, pkg, installer = installer, initiator = initiator)
    private val none = emptyList<Link>()

    @Test fun backupWinsOverEverything() {
        assertEquals(Way.BACKUP, RestorePlan.wayOf(app("a", "com.android.vending"), true, listOf(Link("https://github.com/x/y"))))
    }

    @Test fun githubAndApkLinksInstallHere() {
        assertEquals(Way.DIRECT, RestorePlan.wayOf(app("a"), false, listOf(Link("https://github.com/x/y"))))
        assertEquals(Way.DIRECT, RestorePlan.wayOf(app("a"), false, listOf(Link("https://example.com/app.apk"))))
    }

    @Test fun otherLinksOpenAPage() {
        assertEquals(Way.PAGE, RestorePlan.wayOf(app("a"), false, listOf(Link("https://4pda.to/forum/x"))))
        assertEquals(Way.PAGE, RestorePlan.wayOf(app("a"), false, listOf(Link("https://t.me/chan"))))
    }

    @Test fun linkBeatsStoreAndFirstLinkDecides() {
        val links = listOf(Link("https://example.com/site"), Link("https://github.com/x/y"))
        assertEquals(Way.PAGE, RestorePlan.wayOf(app("a", "com.android.vending"), false, links))
    }

    @Test fun storeOnlyWhenTheAppHasOne() {
        assertEquals(Way.STORE, RestorePlan.wayOf(app("a", "com.android.vending"), false, none))
        assertEquals(Way.STORE, RestorePlan.wayOf(app("a", "org.fdroid.fdroid"), false, none))
        assertEquals(Way.STORE, RestorePlan.wayOf(app("a", "com.aurora.adroid"), false, none))
        assertEquals(Way.STORE, RestorePlan.wayOf(app("a", "ru.vk.store"), false, none))
        for (store in listOf("com.huawei.appmarket", "com.amazon.venezia", "app.accrescent.client", "com.epicgames.portal", "cm.aptoide.pt", "com.apkpure.aegon", "com.apkmirror.helper.prod"))
            assertEquals(store, Way.STORE, RestorePlan.wayOf(app("a", store), false, none))
        assertEquals(Way.STORE, RestorePlan.wayOf(app("a", "com.some.market"), false, none))        // чужой установщик
        assertEquals(Way.SEARCH, RestorePlan.wayOf(app("a", "com.android.packageinstaller"), false, none))   // APK-файл
        assertEquals(Way.SEARCH, RestorePlan.wayOf(app("a", "com.rosan.installer.x.revived"), false, none))
        assertEquals(Way.SEARCH, RestorePlan.wayOf(app("a", "io.github.cselti.appshelf"), false, none))
        assertEquals(Way.SEARCH, RestorePlan.wayOf(app("a", "zed.rainxch.githubstore"), false, none))        // no page for a package name
        assertEquals(Way.SEARCH, RestorePlan.wayOf(app("a"), false, none))
    }

    @Test fun outdatedCopyGivesWayOnlyToSomethingThatInstallsANewerOne() {
        fun use(installer: String, copy: Long, vararg urls: String) =
            RestorePlan.useBackup(AppInfo("a", "a", versionCode = 200, installer = installer), copy, urls.map { Link(it) })
        assertEquals(false, use("com.android.vending", 100))
        assertEquals(false, use("", 100, "https://github.com/x/y"))
        assertEquals(true, use("com.android.vending", 200))                       // the version from the list
        assertEquals(true, use("com.android.vending", 300))
        assertEquals(true, use("com.google.android.packageinstaller", 100))       // nowhere else to get it
        assertEquals(true, use("", 100, "https://4pda.to/forum/x"))               // a page: only by hand
        // a CSV list has no versionCode
        assertEquals(true, RestorePlan.useBackup(app("a", "com.android.vending"), 100, none))
    }

    @Test fun groupsKeepOrderAndSkipEmpty() {
        val apps = listOf(app("s1"), app("p1", "com.android.vending"), app("b1"), app("s2"))
        val g = RestorePlan.group(apps, { it.pkg == "b1" }, { none })
        assertEquals(listOf(Way.BACKUP, Way.STORE, Way.SEARCH), g.keys.toList())
        assertEquals(listOf("s1", "s2"), g.getValue(Way.SEARCH).map { it.pkg })
    }
}
