package io.github.blackwellcode.streamvault.desktop

import java.awt.Rectangle
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Test

class WindowPrefsTest {
    @Test fun savesAndLoadsWindowPreferences() {
        val file = Files.createTempDirectory("window-prefs").resolve("window.json").toFile()
        val expected = WindowPrefs(100, 120, 1280, 800, true)
        expected.save(file)
        assertEquals(expected, WindowPrefs.load(file))
    }

    @Test fun missingOrBrokenFileUsesDefaults() {
        val dir = Files.createTempDirectory("window-prefs").toFile()
        assertEquals(WindowPrefs.DEFAULT, WindowPrefs.load(dir.resolve("missing.json")))
        val broken = dir.resolve("broken.json").apply { writeText("{") }
        assertEquals(WindowPrefs.DEFAULT, WindowPrefs.load(broken))
    }

    @Test fun offscreenWindowIsCenteredOnFirstScreen() {
        val prefs = WindowPrefs(5000, 5000, 1280, 800, false)
        assertEquals(WindowPrefs(320, 140, 1280, 800, false), prefs.adjustedTo(listOf(Rectangle(0, 0, 1920, 1080))))
    }

    @Test fun windowWithOnlyAFewPixelsOnScreenIsCentered() {
        // Secondary monitor unplugged: window extends only 10 px into the primary screen.
        val prefs = WindowPrefs(1910, 100, 1280, 800, false)
        assertEquals(WindowPrefs(320, 140, 1280, 800, false), prefs.adjustedTo(listOf(Rectangle(0, 0, 1920, 1080))))
    }

    @Test fun reachableWindowOnSecondScreenStays() {
        val prefs = WindowPrefs(2000, 100, 1280, 800, true)
        val screens = listOf(Rectangle(0, 0, 1920, 1080), Rectangle(1920, 0, 2560, 1440))
        assertEquals(prefs, prefs.adjustedTo(screens))
    }

    @Test fun oversizedWindowIsShrunkToLargestScreen() {
        val prefs = WindowPrefs(0, 0, 9000, 7000, false)
        assertEquals(WindowPrefs(0, 0, 1920, 1080, false), prefs.adjustedTo(listOf(Rectangle(0, 0, 1920, 1080))))
    }
}
