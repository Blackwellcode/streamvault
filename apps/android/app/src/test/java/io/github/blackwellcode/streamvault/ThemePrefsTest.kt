package io.github.blackwellcode.streamvault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.player.FakeSharedPreferences
import io.github.blackwellcode.streamvault.ui.AppTheme
import java.io.File

class ThemePrefsTest {

    @Test
    fun storeReturnsDefaultWithoutSavedTheme() {
        assertEquals(AppTheme.Vault, ThemeStore(FakeSharedPreferences()).load())
    }

    @Test
    fun storeRoundTripsEveryTheme() {
        val store = ThemeStore(FakeSharedPreferences())
        AppTheme.entries.forEach { theme ->
            store.save(theme)
            assertEquals(theme, store.load())
        }
    }

    @Test
    fun storeFallsBackOnUnknownKey() {
        val prefs = FakeSharedPreferences()
        prefs.edit().putString("theme", "does-not-exist").apply()
        assertEquals(AppTheme.Vault, ThemeStore(prefs).load())
    }

    /** One launcher icon for every theme: a second launcher entry would show the app twice. */
    @Test
    fun manifestDeclaresExactlyOneLauncherEntry() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertEquals(1, Regex("android.intent.category.LAUNCHER").findAll(manifest).count())
        assertTrue(manifest.contains("""android:icon="@mipmap/ic_launcher""""))
        assertTrue(File("src/main/res/mipmap-anydpi-v26/ic_launcher.xml").isFile)
    }
}
