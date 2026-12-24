package io.github.blackwellcode.streamvault.desktop

import java.awt.Rectangle
import org.junit.Assert.assertEquals
import org.junit.Test

class WindowPrefsMovedToTest {
    @Test fun windowInScreenCenterStaysUnchanged() {
        val prefs = WindowPrefs(100, 100, 400, 300, false)
        assertEquals(prefs, prefs.movedTo(Rectangle(0, 0, 1000, 800)))
    }

    @Test fun centersOnTargetScreenEvenWithNegativeOrigin() {
        val prefs = WindowPrefs(100, 100, 400, 300, true)
        assertEquals(WindowPrefs(-900, 250, 400, 300, true), prefs.movedTo(Rectangle(-1200, 0, 1000, 800)))
    }

    @Test fun limitsSizeToTargetScreen() {
        val prefs = WindowPrefs(2000, 0, 1200, 900, false)
        assertEquals(WindowPrefs(0, 0, 1000, 800, false), prefs.movedTo(Rectangle(0, 0, 1000, 800)))
    }
}
