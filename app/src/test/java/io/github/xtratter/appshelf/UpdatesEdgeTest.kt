package io.github.xtratter.appshelf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdatesEdgeTest {
    @Test fun numbersTakeFirstDottedGroup() {
        assertEquals(emptyList<Int>(), Updates.numbers(""))
        assertEquals(emptyList<Int>(), Updates.numbers("nightly"))
        assertEquals(listOf(1), Updates.numbers("v1"))
        assertEquals(listOf(2024, 5, 1), Updates.numbers("release-2024.5.1-rc2"))
    }

    @Test fun newerIgnoresTrailingZerosAndSuffixes() {
        assertEquals(false, Updates.newer("1.0.0", "1.0"))
        assertEquals(false, Updates.newer("1.0", "1.0.0"))
        assertEquals(true, Updates.newer("1.0.1", "1.0"))
        assertEquals(false, Updates.newer("v1.2.3", "1.2.3-debug"))
        assertEquals(true, Updates.newer("2024.01.02", "1.9"))
        assertEquals(null, Updates.newer("1.0", ""))
        assertEquals(null, Updates.newer("", "1.0"))
    }

    @Test fun briefVersionKeepsWhatPeopleCompare() {
        for ((full, brief) in listOf(
            "1.38.3" to "1.38.3", "v2.1" to "2.1", "17" to "17", "" to "",
            // build numbers and more than three numbers
            "145.0.7632.218" to "145.0.7632", "17.0.0.889642762" to "17.0.0", "1.0.866414232" to "1.0", "1.2.565520-stub" to "1.2",
            "8.7 (881990392)" to "8.7", "2026.03.0-857911644-release" to "2026.03.0", "26.11.36 (260800-892401869)" to "26.11.36",
            "20241205" to "20241205",
            // architectures and other endings, but not marks of a test version
            "17.11.56.ve.x86_64" to "17.11.56", "17.2.2.895242737-preload-x86_64" to "17.2.2", "33 system image" to "33",
            "1.10.2-beta" to "1.10.2-beta", "1.10.2-beta.3+45" to "1.10.2-beta.3", "2.0rc1" to "2.0rc1", "1.0-developer" to "1.0", "1.0-release" to "1.0",
            // dates
            "2021-11" to "2021-11", "2026-05-01S+" to "2026-05-01",
            // not a number at the start
            "S-initial" to "S-initial", "aml_370546200" to "aml_37054…",
        )) assertEquals(full, brief, Updates.brief(full))
    }

    @Test fun pickApkEdgeCases() {
        assertNull(Updates.pickApk(emptyList(), "arm64-v8a"))
        assertNull(Updates.pickApk(listOf("source.zip", "app.apks"), "arm64-v8a"))
        assertEquals("App-Release.APK", Updates.pickApk(listOf("App-Release.APK"), "arm64-v8a"))
        // x86 не должен путаться с x86_64 и наоборот
        assertEquals("app-x86.apk", Updates.pickApk(listOf("app-x86_64.apk", "app-x86.apk"), "x86"))
        assertEquals("app-x86_64.apk", Updates.pickApk(listOf("app-x86_64.apk", "app-x86.apk"), "x86_64"))
        assertNull(Updates.pickApk(listOf("app-x86_64.apk"), "x86"))   // 64-битная сборка на 32-битный x86 не встанет
        assertNull(Updates.pickApk(listOf("app-arm64-v8a.apk"), "armeabi-v7a"))
        assertEquals("app-armeabi-v7a.apk", Updates.pickApk(listOf("app-arm64-v8a.apk", "app-armeabi-v7a.apk"), "armeabi-v7a"))
    }

    @Test fun repoOfCleansUrl() {
        assertEquals("a/b", Updates.repoOf("https://github.com/a/b"))
        assertEquals("a/b", Updates.repoOf("http://github.com/a/b/"))
        assertEquals("a/b", Updates.repoOf("https://github.com/a/b.git"))
        assertEquals("a/b", Updates.repoOf("https://github.com/a/b?tab=readme#top"))
        assertEquals("a/b", Updates.repoOf(" https://github.com/a/b/releases/tag/v1 "))
        assertNull(Updates.repoOf("https://github.com/a"))
        assertNull(Updates.repoOf("https://gitlab.com/a/b"))
    }
}
