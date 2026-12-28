package io.github.xtratter.appshelf

import org.junit.Assert.assertEquals
import org.junit.Test

class ApkBackupTest {
    private val self = "io.github.xtratter.appshelf"
    private val apps = listOf(
        AppInfo("Unknown", "unknown"),
        AppInfo("Play", "play", installer = "com.android.vending"),
        AppInfo("Apk", "apk", installer = "com.google.android.packageinstaller"),
        AppInfo("Camera", "system", system = true),
        AppInfo("Updated here", "ours", installer = self),
        AppInfo("AppShelf", self, installer = "com.google.android.packageinstaller"),
    )

    private fun pick(scope: ApkBackup.Scope, only: Set<String>? = null) = ApkBackup.pick(apps, self, scope, only).map { it.pkg }

    @Test
    fun scopeDecidesWithoutASelection() {
        assertEquals(listOf("apk", "unknown", "ours"), pick(ApkBackup.Scope.APK_ONLY))
        assertEquals(listOf("apk", "play", "unknown", "ours"), pick(ApkBackup.Scope.ALL))
    }

    @Test
    fun newCopyReplacesOlderVersionsOnly() {
        val names = listOf("a.b__9.apk", "a.b__10.apks", "a.b__20.apk", "a.b.c__1.apk", "notes.txt")
        assertEquals(listOf("a.b__9.apk", "a.b__10.apks"), ApkBackup.replaced(names, "a.b", 10))   // 10: another kind of file
        assertEquals(emptyList<String>(), ApkBackup.replaced(names, "a.b", 8))
        assertEquals(listOf("a.b.c__1.apk"), ApkBackup.replaced(names, "a.b.c", 5))
    }

    @Test
    fun selectionIgnoresTheScopeButNotSystemAppsAndAppShelf() {
        for (scope in ApkBackup.Scope.entries) {
            assertEquals(listOf("play"), pick(scope, setOf("play", "system", self)))
            assertEquals(emptyList<String>(), pick(scope, setOf("system", self)))
        }
    }
}
