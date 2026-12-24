package io.github.blackwellcode.streamvault.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class VodMenuTest {

    @Test
    fun watchedAlwaysOffersOnlyMarkUnwatched() {
        assertEquals(
            listOf(VodMenuAction.MarkUnwatched),
            vodMenuActions(watched = true, progress = null, inContinueRail = false),
        )
        assertEquals(
            listOf(VodMenuAction.MarkUnwatched),
            vodMenuActions(watched = true, progress = 0.5f, inContinueRail = false),
        )
        assertEquals(
            listOf(VodMenuAction.MarkUnwatched),
            vodMenuActions(watched = true, progress = null, inContinueRail = true),
        )
        assertEquals(
            listOf(VodMenuAction.MarkUnwatched),
            vodMenuActions(watched = true, progress = 0.5f, inContinueRail = true),
        )
    }

    @Test
    fun unwatchedWithoutProgressOutsideContinueOffersOnlyMarkWatched() {
        assertEquals(
            listOf(VodMenuAction.MarkWatched),
            vodMenuActions(watched = false, progress = null, inContinueRail = false),
        )
    }

    @Test
    fun unwatchedWithProgressOutsideContinueOffersMarkWatchedAndMarkUnwatched() {
        assertEquals(
            listOf(VodMenuAction.MarkWatched, VodMenuAction.MarkUnwatched),
            vodMenuActions(watched = false, progress = 0.5f, inContinueRail = false),
        )
    }

    @Test
    fun unwatchedInContinueRailOffersMarkWatchedAndRemoveFromContinue() {
        assertEquals(
            listOf(VodMenuAction.MarkWatched, VodMenuAction.RemoveFromContinue),
            vodMenuActions(watched = false, progress = null, inContinueRail = true),
        )
        assertEquals(
            listOf(VodMenuAction.MarkWatched, VodMenuAction.RemoveFromContinue),
            vodMenuActions(watched = false, progress = 0.5f, inContinueRail = true),
        )
    }
}
