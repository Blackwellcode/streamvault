package io.github.blackwellcode.streamvault.player

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks all combinations of playback, picture-in-picture, and screen on. */
class BackgroundPolicyTest {
    @Test
    fun keepPlayingMatchesEveryStateCombination() {
        val cases = listOf(
            Case(false, false, false, false),
            Case(false, false, true, false),
            Case(false, true, false, false),
            Case(false, true, true, false),
            Case(true, false, false, true),
            Case(true, false, true, true),
            Case(true, true, false, true),
            Case(true, true, true, false),
        )

        cases.forEach { case ->
            assertEquals(
                "playing=${case.isPlaying}, pip=${case.inPip}, screenOn=${case.screenOn}",
                case.expected,
                BackgroundPolicy.keepPlayingOnStop(case.isPlaying, case.inPip, case.screenOn),
            )
        }
    }

    @Test
    fun wantsPlaybackWhileBufferingOrReadyButNotIdleOrEnded() {
        assertTrue(BackgroundPolicy.wantsPlayback(true, Player.STATE_READY))
        assertTrue(BackgroundPolicy.wantsPlayback(true, Player.STATE_BUFFERING))
        assertFalse(BackgroundPolicy.wantsPlayback(true, Player.STATE_IDLE))
        assertFalse(BackgroundPolicy.wantsPlayback(true, Player.STATE_ENDED))
        assertFalse(BackgroundPolicy.wantsPlayback(false, Player.STATE_READY))
        assertFalse(BackgroundPolicy.wantsPlayback(false, Player.STATE_BUFFERING))
    }

    private data class Case(
        val isPlaying: Boolean,
        val inPip: Boolean,
        val screenOn: Boolean,
        val expected: Boolean,
    )
}
