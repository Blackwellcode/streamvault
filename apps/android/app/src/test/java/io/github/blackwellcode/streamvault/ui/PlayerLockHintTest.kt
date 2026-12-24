package io.github.blackwellcode.streamvault.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerLockHintTest {
    @Test
    fun visibilityExpiresAtThreeSeconds() {
        assertTrue(lockHintVisible(1_000L, 3_999L))
        assertFalse(lockHintVisible(1_000L, 4_000L))
        assertFalse(lockHintVisible(1_000L, 4_001L))
    }

    @Test
    fun hiddenWithoutTap() {
        assertFalse(lockHintVisible(0L, 5_000L))
    }
}
