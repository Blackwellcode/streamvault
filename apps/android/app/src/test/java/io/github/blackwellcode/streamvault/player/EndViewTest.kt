package io.github.blackwellcode.streamvault.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import io.github.blackwellcode.streamvault.data.Vod

class EndViewTest {

    private val ended = PlayerUiState(phase = PlayerPhase.Ready, ended = true)

    @Test
    fun nothingWhilePlaying() {
        assertNull(endViewOf(ended.copy(ended = false), hasNextPart = true))
    }

    @Test
    fun replayAloneWithoutNextPart() {
        assertEquals(EndView.Replay, endViewOf(ended, hasNextPart = false))
    }

    @Test
    fun replayAndNextWithNextPart() {
        assertEquals(EndView.ReplayAndNext, endViewOf(ended, hasNextPart = true))
    }

    @Test
    fun countdownHasPriority() {
        assertNull(endViewOf(ended.copy(autoNext = AutoNextState(VOD, 5)), hasNextPart = true))
    }

    @Test
    fun slotRequestAndHintsHavePriority() {
        listOf(PlayerPhase.Claiming, PlayerPhase.Busy("busy", 3), PlayerPhase.Error("error")).forEach {
            assertNull(endViewOf(ended.copy(phase = it), hasNextPart = true))
        }
    }

    private companion object {
        val VOD = Vod(
            channel = "demo", name = "part2", title = "Part 2", category = "", durationSec = 60, recordedTs = 2,
            sizeBytes = null, thumbUrl = "", mediaUrl = "", chatUrl = "",
        )
    }
}
