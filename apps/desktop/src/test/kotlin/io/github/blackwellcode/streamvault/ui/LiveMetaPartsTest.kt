package io.github.blackwellcode.streamvault.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.blackwellcode.streamvault.desktop.live.StreamInfo
import io.github.blackwellcode.streamvault.player.LiveUiState
import java.time.Instant
import java.time.ZoneId

class LiveMetaPartsTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val now = Instant.parse("2026-12-08T10:23:45Z")
    private val start = Instant.parse("2026-12-08T09:00:00Z")

    private fun texts(state: LiveUiState, info: StreamInfo?) = liveMetaParts(state, info, now, zone).map { it.text }

    @Test fun fullInfoShowsAllParts() {
        val info = StreamInfo(game = "Info game", viewers = 5, startedAt = start, live = true, recording = true)
        assertEquals(
            listOf("Just Chatting", "1,234 viewers", "Live for 1:23:45 (started 10:00)", "Recording"),
            texts(LiveUiState(game = "Just Chatting", viewers = 1234), info),
        )
    }

    @Test fun fallsBackToStreamInfoForGameAndViewers() {
        val info = StreamInfo(game = "Info game", viewers = 7, startedAt = start, live = true)
        assertEquals(
            listOf("Info game", "7 viewers", "Live for 1:23:45 (started 10:00)"),
            texts(LiveUiState(), info),
        )
    }

    @Test fun notLiveHidesUptimeButKeepsRecording() {
        val info = StreamInfo(startedAt = start, live = false, recording = true)
        assertEquals(listOf("Recording"), texts(LiveUiState(), info))
    }

    @Test fun withoutInfoOnlyReadyData() {
        assertEquals(listOf("Game", "3 viewers"), texts(LiveUiState(game = "Game", viewers = 3), null))
        assertEquals(emptyList<String>(), texts(LiveUiState(), null))
    }

    @Test fun gameIsHighlighted() {
        val parts = liveMetaParts(LiveUiState(game = "Game"), null, now, zone)
        assertEquals(true, parts.single().highlight)
    }
}
