package io.github.blackwellcode.streamvault.desktop.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpeningClickGuardTest {
    private var now = 10_000L
    private val guard = OpeningClickGuard { now }

    @Test
    fun `the second click of a double click on the card does not pause`() {
        guard.opened()
        now += 200
        assertFalse(guard.accepts(1))
    }

    @Test
    fun `later clicks and double clicks count`() {
        guard.opened()
        now += OpeningClickGuard.SETTLE_MS
        assertTrue(guard.accepts(1))
        assertTrue(guard.accepts(2))
    }

    @Test
    fun `a double click across the limit counts fully or not at all`() {
        guard.opened()
        now += OpeningClickGuard.SETTLE_MS - 10
        assertFalse(guard.accepts(1))
        now += 20
        assertFalse(guard.accepts(2))
        assertTrue(guard.accepts(1))
    }
}
