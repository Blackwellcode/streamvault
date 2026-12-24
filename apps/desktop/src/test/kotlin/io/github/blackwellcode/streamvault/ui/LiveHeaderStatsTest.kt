package io.github.blackwellcode.streamvault.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.blackwellcode.streamvault.desktop.live.StreamInfo
import io.github.blackwellcode.streamvault.player.LiveUiState
import java.time.Instant
import java.time.ZoneId

class LiveHeaderStatsTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val now = Instant.parse("2026-12-08T10:23:45Z")
    private val start = Instant.parse("2026-12-08T09:00:00Z")

    @Test fun fullInfoShowsAllStats() {
        val info = StreamInfo(game = "Info game", viewers = 5, startedAt = start, live = true, recording = true)
        assertEquals(
            LiveHeaderStats("Just Chatting", "1,234", "1:23:45", "10:00", true),
            liveHeaderStats(LiveUiState(game = "Just Chatting", viewers = 1234), info, now, zone),
        )
    }

    @Test fun fallsBackToStreamInfoForGameAndViewers() {
        val info = StreamInfo(game = "Info game", viewers = 7, startedAt = start, live = true)
        assertEquals(
            LiveHeaderStats("Info game", "7", "1:23:45", "10:00", false),
            liveHeaderStats(LiveUiState(), info, now, zone),
        )
    }

    @Test fun notLiveHidesStreamStatsButKeepsRecording() {
        val info = StreamInfo(startedAt = start, live = false, recording = true)
        assertEquals(
            LiveHeaderStats("", null, null, null, true),
            liveHeaderStats(LiveUiState(), info, now, zone),
        )
    }

    @Test fun withoutInfoUsesReadyData() {
        assertEquals(
            LiveHeaderStats("Game", "3", null, null, false),
            liveHeaderStats(LiveUiState(game = "Game", viewers = 3), null, now, zone),
        )
    }

    @Test fun startFromYesterdayUsesYesterdayLabel() {
        val info = StreamInfo(startedAt = Instant.parse("2026-12-07T20:00:00Z"), live = true)
        assertEquals("yesterday 21:00", liveHeaderStats(LiveUiState(), info, now, zone).startTime)
    }
}
