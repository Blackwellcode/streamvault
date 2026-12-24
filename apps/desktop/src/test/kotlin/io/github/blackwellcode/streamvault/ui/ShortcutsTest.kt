package io.github.blackwellcode.streamvault.ui

import androidx.compose.ui.input.key.Key
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShortcutsTest {
    @Test fun reloadIsOnlyPlainF5() {
        assertEquals(Shortcut.Reload, shortcutFor(Key.F5, ctrl = false, alt = false))
        assertNull(shortcutFor(Key.F5, ctrl = true, alt = false))
        assertNull(shortcutFor(Key.F5, ctrl = false, alt = true))
    }

    @Test fun backSupportsEscapeAndAltLeft() {
        assertEquals(Shortcut.Back, shortcutFor(Key.Escape, ctrl = false, alt = false))
        assertEquals(Shortcut.Back, shortcutFor(Key.DirectionLeft, ctrl = false, alt = true))
        assertNull(shortcutFor(Key.Escape, ctrl = true, alt = false))
        assertNull(shortcutFor(Key.DirectionLeft, ctrl = false, alt = false))
        assertNull(shortcutFor(Key.DirectionLeft, ctrl = true, alt = true))
    }

    @Test fun searchIsOnlyCtrlF() {
        assertEquals(Shortcut.Search, shortcutFor(Key.F, ctrl = true, alt = false))
        assertNull(shortcutFor(Key.F, ctrl = false, alt = false))
        assertNull(shortcutFor(Key.F, ctrl = false, alt = true))
        assertNull(shortcutFor(Key.F, ctrl = true, alt = true))
    }

    @Test fun unrelatedKeysAreNotShortcuts() {
        assertNull(shortcutFor(Key.Spacebar, ctrl = false, alt = false))
        assertNull(shortcutFor(Key.DirectionUp, ctrl = false, alt = false))
        assertNull(shortcutFor(Key.M, ctrl = false, alt = false))
        assertNull(shortcutFor(Key.F, ctrl = false, alt = false))
    }
}
