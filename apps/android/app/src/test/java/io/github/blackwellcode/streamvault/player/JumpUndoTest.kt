package io.github.blackwellcode.streamvault.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JumpUndoTest {

    private val undo = JumpUndo()

    @Test
    fun smallJumpOffersNothing() {
        assertNull(undo.onJump(fromMs = 100_000, toMs = 110_000, nowMs = 0))
    }

    @Test
    fun bigJumpOffersStart() {
        assertEquals(100_000L, undo.onJump(fromMs = 100_000, toMs = 900_000, nowMs = 0))
        assertEquals(100_000L, undo.target(7_999))
    }

    @Test
    fun jumpBackwardsCountsToo() {
        assertEquals(900_000L, undo.onJump(fromMs = 900_000, toMs = 0, nowMs = 0))
    }

    @Test
    fun chainKeepsFirstStartAndRestartsWindow() {
        undo.onJump(100_000, 900_000, 0)

        assertEquals(100_000L, undo.onJump(900_000, 2_000_000, 7_000))
        assertEquals(100_000L, undo.target(14_999))
        assertNull(undo.target(15_000))
    }

    @Test
    fun smallJumpKeepsTargetWithoutExtendingWindow() {
        undo.onJump(100_000, 900_000, 0)

        assertEquals(100_000L, undo.onJump(900_000, 910_000, 5_000))
        assertEquals(3_000L, undo.remainingMs(5_000))
    }

    @Test
    fun afterExpiryNewJumpStartsFresh() {
        undo.onJump(100_000, 900_000, 0)

        assertEquals(905_000L, undo.onJump(905_000, 2_000_000, 8_000))
    }

    @Test
    fun returningNearTargetClears() {
        undo.onJump(100_000, 900_000, 0)

        assertNull(undo.onJump(900_000, 130_000, 2_000))
        assertNull(undo.target(2_000))
    }

    @Test
    fun clearForgets() {
        undo.onJump(100_000, 900_000, 0)
        undo.clear()

        assertNull(undo.target(1))
    }
}
