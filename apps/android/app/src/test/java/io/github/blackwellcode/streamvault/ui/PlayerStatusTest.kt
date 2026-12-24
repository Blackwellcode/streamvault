package io.github.blackwellcode.streamvault.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import io.github.blackwellcode.streamvault.live.StreamInfo
import java.time.Instant
import java.time.ZoneId

class PlayerStatusTest {

    private val start = Instant.parse("2026-12-24T10:00:00Z")
    private val zone = ZoneId.of("UTC")
    private fun text(status: PlayerStatus, sec: Long) = statusLine(status, start.plusSeconds(sec), zone).text

    @Test
    fun uptimeIsWordedLikeTheDesktopApp() {
        val live = PlayerStatus(start)
        assertEquals("Live for 0:00:00 (started 10:00)", text(live, -30))
        assertEquals("Live for 0:00:59 (started 10:00)", text(live, 59))
        assertEquals("Live for 2:13:59 (started 10:00)", text(live, 2 * 3_600 + 13 * 60 + 59))
        assertEquals("Live for 25:05:00 (started yesterday 10:00)", text(live, 25 * 3_600 + 5 * 60))
    }

    @Test
    fun missingPartsAreLeftOut() {
        assertEquals("", text(PlayerStatus(), 7_980))
        assertEquals(watchedLiveLabel(2_520), text(PlayerStatus(watchedSec = 2_520), 7_980))
        assertEquals("Recording", text(PlayerStatus(recording = true), 7_980))
        assertEquals(
            "Live for 2:13:00 (started 10:00) · Recording · ${watchedLiveLabel(3_900)}",
            text(PlayerStatus(start, true, 3_900), 7_980),
        )
    }

    @Test
    fun startTimeOnlyWhileLive() {
        assertEquals(start, livePlayerStatus(StreamInfo(startedAt = start, live = true), 0).startedAt)
        assertNull(livePlayerStatus(StreamInfo(startedAt = start, live = false), 0).startedAt)
        assertEquals(PlayerStatus(watchedSec = 9), livePlayerStatus(null, 9))
    }
}
