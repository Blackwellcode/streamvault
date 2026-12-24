package io.github.blackwellcode.streamvault.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoNextStoreTest {
    @Test fun continuesWithoutCountdownInBackground() {
        assertEquals(AUTO_NEXT_COUNTDOWN_SEC, autoNextCountdownSec(inBackground = false))
        assertEquals(0, autoNextCountdownSec(inBackground = true))
    }

    @Test fun startsOnlyWhenEnabledNotStoppingAndTargetExists() {
        assertTrue(shouldStartAutoNext(true, false, true))
        assertFalse(shouldStartAutoNext(false, false, true))
        assertFalse(shouldStartAutoNext(true, true, true))
        assertFalse(shouldStartAutoNext(true, false, false))
    }

    @Test fun storeDefaultAndRoundTrip() {
        val prefs = FakeSharedPreferences()
        val store = AutoNextStore(prefs)
        assertTrue(store.isEnabled())
        store.setEnabled(false)
        assertFalse(store.isEnabled())
        store.setEnabled(true)
        assertTrue(store.isEnabled())
        assertEquals("auto_next", AutoNextStore.KEY_AUTO_NEXT)
    }
}
