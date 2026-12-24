package io.github.blackwellcode.streamvault.player

import androidx.media3.common.Player
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SlotWaitTest {
    @Test fun tryNowKeepsTheChoiceMadeWhileWaiting() {
        val busy = PlayerPhase.Busy("All slots are taken", 12)
        assertTrue(SlotWait.startsAfterRetry(busy, startsWhenGranted = true))
        assertFalse(SlotWait.startsAfterRetry(busy, startsWhenGranted = false))
    }

    @Test fun tryAgainAfterAnErrorPlays() =
        assertTrue(SlotWait.startsAfterRetry(PlayerPhase.Error("Connection lost."), startsWhenGranted = false))

    @Test fun finishedVideoTakesNoSlotOnReturn() {
        assertFalse(SlotWait.claimsOnReturn(Player.STATE_ENDED, mediaStale = false))
        assertTrue(SlotWait.claimsOnReturn(Player.STATE_READY, mediaStale = false))
        assertTrue("no player yet", SlotWait.claimsOnReturn(null, mediaStale = false))
    }

    @Test fun nextPartStillNeedsItsSlot() =
        assertTrue(SlotWait.claimsOnReturn(Player.STATE_ENDED, mediaStale = true))
}
