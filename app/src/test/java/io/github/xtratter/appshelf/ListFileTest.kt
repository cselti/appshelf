package io.github.xtratter.appshelf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class ListFileTest {
    private val apps = listOf(
        AppInfo("Яндекс Музыка", "ru.yandex.music", "7.1", 700, "com.android.vending", firstInstall = 1_700_000_000_000),
        AppInfo("DroidTop", "io.github.xtratter.droidtop", "1.10", 17, "com.google.android.packageinstaller",
            "org.telegram.messenger", 1_750_000_000_000),
        AppInfo("Ёлка", "ru.elka", installer = "org.fdroid.fdroid"),
        AppInfo("aurora, \"quoted\"\nname", "com.example.q", installer = "com.aurora.store"),
        AppInfo("Camera", "com.android.camera", system = true),
    )

    @Test
    fun detectsSources() {
        assertEquals(Source.PLAY, apps[0].source)
        assertEquals(Source.APK, apps[1].source)
        assertEquals(Source.FDROID, apps[2].source)
        for (client in listOf("com.aurora.adroid", "eu.bubu1.fdroidclassic", "nya.kitsunyan.foxydroid", "org.fdroid.fdroid.privileged"))
            assertEquals(client, Source.FDROID, AppInfo("x", "x", installer = client).source)
        assertEquals(Source.ACCRESCENT, AppInfo("x", "x", installer = "app.accrescent.client").source)
        assertEquals(Source.APPGALLERY, AppInfo("x", "x", installer = "com.huawei.appmarket").source)
        assertEquals(Source.AMAZON, AppInfo("x", "x", installer = "com.amazon.venezia").source)
        for (build in listOf("com.aurora.store.nightly", "com.aurora.store.tv")) assertEquals(build, Source.AURORA, AppInfo("x", "x", installer = build).source)
        assertEquals(Source.AURORA, apps[3].source)
        assertEquals(Source.PREINSTALLED, apps[4].source)
        for (self in listOf("io.github.cselti.appshelf", "io.github.xtratter.appshelf")) assertEquals(self, Source.APPSHELF, AppInfo("x", "x", installer = self).source)
        assertEquals(Source.OTHER, AppInfo("x", "x", installer = "com.some.store").source)
        assertEquals(Source.UNKNOWN, AppInfo("x", "x").source)
        assertEquals(Source.APK, AppInfo("x", "x", initiator = "com.android.chrome").source)
        // системное приложение, обновлённое из Play, — из Play
        assertEquals(Source.PLAY, AppInfo("x", "x", installer = "com.android.vending", system = true).source)
    }

    @Test
    fun appsThatInstallFilesAreNoStores() {
        for (i in listOf("com.rosan.installer.x", "com.rosan.installer.x.revived", "com.aefyr.sai", "com.aefyr.sai.fdroid", "io.github.muntashirakon.AppManager")) {
            assertEquals(i, Source.APK, AppInfo("x", "x", installer = i).source)
            val (by, from) = Apps.origin(i, i)
            assertEquals(i, i to "", by to from)
            // the store that such an app was told to name
            assertEquals(i, "com.android.vending" to "", Apps.origin("com.android.vending", i))
        }
    }

    @Test
    fun detectsStoresThatPassTheirFilesOn() {
        val stores = mapOf("com.epicgames.portal" to Source.EPIC, "cm.aptoide.pt" to Source.APTOIDE, "cm.aptoidetv.pt" to Source.APTOIDE,
            "com.aptoide.android.aptoidegames" to Source.APTOIDE, "com.apkpure.aegon" to Source.APKPURE, "com.apkmirror.helper.prod" to Source.APKMIRROR)
        for ((pkg, source) in stores) {
            assertEquals(pkg, source, AppInfo("x", "x", installer = pkg).source)
            assertEquals(pkg, source, AppInfo("x", "x", initiator = pkg).source)
            assertEquals(pkg, source, AppInfo("x", "x", installer = "com.google.android.packageinstaller", initiator = pkg).source)
            assertEquals(pkg, Source.PLAY, AppInfo("x", "x", installer = "com.android.vending", initiator = pkg).source)
        }
        // no package belongs to two sources
        val all = Source.entries.flatMap { it.stores }
        assertEquals(all.distinct(), all)
        // the other stores are not guessed from the initiator
        assertEquals(Source.APK, AppInfo("x", "x", installer = "com.google.android.packageinstaller", initiator = "org.fdroid.fdroid").source)
    }

    @Test
    fun detectsKomiStoreAlsoAsTheInitiator() {
        val komi = "zed.rainxch.githubstore"
        fun source(installer: String, initiator: String) = AppInfo("x", "x", installer = installer, initiator = initiator).source
        assertEquals(Source.KOMI, source(komi, ""))
        assertEquals(Source.KOMI, source("", komi))
        for (i in Source.PACKAGE_INSTALLERS) assertEquals(i, Source.KOMI, source(i, komi))
        // another store that has taken the app over
        assertEquals(Source.PLAY, source("com.android.vending", komi))
        assertEquals(Source.OTHER, source("com.some.store", komi))
        // any other app that a file was opened from
        assertEquals(Source.APK, source("com.google.android.packageinstaller", "org.telegram.messenger"))
        // a saved list keeps it
        val app = AppInfo("x", "x", installer = "com.google.android.packageinstaller", initiator = komi)
        assertEquals(Source.KOMI, ListFile.read(ListFile.write(Snapshot(1, "phone", listOf(app)), Format.JSON)).apps.single().source)
    }

    @Test
    fun sortsByNameLikeADictionary() {
        val names = ListFile.sorted(apps, Locale("ru")).map { it.label.take(5) }
        // регистр не важен, латиница перед кириллицей, «Ёлка» рядом с «Е…», а не в конце
        assertEquals(listOf("auror", "Camer", "Droid", "Ёлка", "Яндек"), names)
        assertEquals("Е", ListFile.section("ёлка"))
        assertEquals("#", ListFile.section("4PDA"))
        assertEquals("D", ListFile.section("  droid"))
        // marks of the text direction, as some languages of Android put them before a name, a zero-width space and a BOM
        assertEquals("A", ListFile.section("\u200E\u200F\u200Eandroid"))
        assertEquals("Е", ListFile.section("\u202A\u200B ёлка"))
        assertEquals("#", ListFile.section("\u200E4PDA"))
        assertEquals("A", ListFile.initial("\uFEFFapp"))
        for (s in listOf("", " ", "\u200E")) { assertEquals("#", ListFile.section(s)); assertEquals("", ListFile.initial(s)) }
    }

    @Test
    fun jsonRoundTrip() {
        val s = Snapshot(1_760_000_000_000, "Xiaomi POCO F3 · Android 16", apps)
        val back = ListFile.read(ListFile.write(s, Format.JSON))
        assertEquals(s.created, back.created)
        assertEquals(s.device, back.device)
        assertEquals(apps, back.apps)
    }

    @Test
    fun categoryAndSizeOfAnAppAreNotWritten() {
        val known = apps.map { it.copy(category = Category.GAMES, size = 12_345) }
        for (f in Format.entries)
            assertEquals(f.name, ListFile.write(Snapshot(1, "phone", apps), f), ListFile.write(Snapshot(1, "phone", known), f))
        assertEquals(apps, ListFile.read(ListFile.write(Snapshot(1, "phone", known), Format.JSON)).apps)
    }

    @Test
    fun csvRoundTripKeepsQuotesCommasAndNewlines() {
        val text = ListFile.write(Snapshot(0, "", apps), Format.CSV)
        val back = ListFile.read(text).apps
        assertEquals(apps.map { it.pkg }, back.map { it.pkg })
        assertEquals("aurora, \"quoted\"\nname", back[3].label)
        assertEquals("org.telegram.messenger", back[1].initiator)
        assertEquals(ListFile.date(apps[0].firstInstall), ListFile.date(back[0].firstInstall))
        assertTrue(back[4].system)
    }

    @Test
    fun readsForeignCsvWithOnlyPackageColumn() {
        val back = ListFile.read("﻿Package\r\ncom.a\r\n\r\ncom.b\n").apps
        assertEquals(listOf("com.a", "com.b"), back.map { it.pkg })
        assertEquals("com.a", back[0].label)
    }

    @Test
    fun markdownTableEscapesPipes() {
        val md = ListFile.write(Snapshot(0, "Phone", listOf(AppInfo("A|B", "com.ab", installer = "com.android.vending"))),
            Format.MARKDOWN) { if (it == Source.PLAY) "Google Play" else it.name }
        assertTrue(md, "| A\\|B | `com.ab` | Google Play |" in md)
    }

    @Test
    fun ownFormatOnlyForFilesThatLoseNothing() {
        val s = Snapshot(0, "", apps)
        assertEquals(Format.JSON, ListFile.ownFormat(ListFile.write(s, Format.JSON)))
        assertEquals(Format.CSV, ListFile.ownFormat(ListFile.write(s, Format.CSV)))
        assertEquals(Format.CSV, ListFile.ownFormat("\uFEFFlabel,package,version\r\nA,com.a,1\r\n"))   // older, fewer columns
        assertEquals(null, ListFile.ownFormat("Package,Rating\r\ncom.a,5\r\n"))
    }

    @Test
    fun recognizesDatedVersions() {
        assertTrue(ListFile.isVersionOf(ListFile.versionName("AppShelf.json", 1_760_000_000_000), "AppShelf.json"))
        assertTrue(!ListFile.isVersionOf("AppShelf.json", "AppShelf.json"))
        assertTrue(!ListFile.isVersionOf("AppShelf-2026-11-13.json", "AppShelf.json"))
    }

    @Test
    fun fullListSkipsHiddenSystemAppsAndLeftOutOnes() {
        fun pkgs(showSystem: Boolean, excluded: Set<String>) = ListFile.chosen(apps, showSystem, excluded).map { it.pkg }
        assertEquals(listOf("ru.yandex.music", "io.github.xtratter.droidtop", "com.example.q"), pkgs(false, setOf("ru.elka")))
        assertEquals(apps.map { it.pkg }, pkgs(true, emptySet()))
    }

    @Test
    fun selectionIsExactlyTheSelectedApps() {
        // one is left out of the regular list, the other is a hidden system app
        val only = setOf("ru.elka", "com.android.camera")
        assertEquals(only, ListFile.chosen(apps, false, setOf("ru.elka"), only).mapTo(HashSet()) { it.pkg })
        assertEquals(emptyList<AppInfo>(), ListFile.chosen(apps, true, emptySet(), emptySet()))
    }

    @Test
    fun allMarksLeftOutAppsOnlyWhenNothingElseIsShown() {
        assertEquals(listOf("ru.yandex.music"), ListFile.markAll(listOf(apps[0], apps[2]), setOf("ru.elka")))
        assertEquals(listOf("ru.elka"), ListFile.markAll(listOf(apps[2]), setOf("ru.elka")))
        assertEquals(emptyList<String>(), ListFile.markAll(emptyList(), setOf("ru.elka")))
    }

    @Test
    fun suggestedFileNames() {
        val ms = 1_760_000_000_000
        val day = ListFile.date(ms)
        assertEquals("AppShelf-$day.json", ListFile.fileName(ms, Format.JSON))
        assertEquals("AppShelf-$day.md", ListFile.fileName(ms, Format.MARKDOWN))
        val selected = ListFile.fileName(ms, Format.JSON, selection = true)
        assertEquals("AppShelf-selected-$day.json", selected)
        // rotation of backup versions must never delete it, even on a phone named «selected»
        for (base in listOf(Sync.FILE, LocalBackup.baseName("selected"), LocalBackup.baseName("Pixel 8")))
            assertTrue(!ListFile.isVersionOf(selected, base))
        // a selection is not taken for the whole list of a phone
        assertTrue(ListFile.isSelection(selected))
        for (name in listOf(ListFile.fileName(ms, Format.JSON), Sync.FILE, ListFile.versionName(Sync.FILE, ms)))
            assertTrue(!ListFile.isSelection(name))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOtherJson() {
        ListFile.read("""{"apps": []}""")
    }
}
