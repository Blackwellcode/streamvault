package io.github.blackwellcode.streamvault.desktop.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

class StreamInfoFormatTest {

    private val zone = ZoneId.of("Europe/Berlin")

    private fun berlin(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0): Instant =
        LocalDateTime.of(year, month, day, hour, minute).atZone(zone).toInstant()

    @Test
    fun uptimeZeroSeconds() {
        val now = berlin(2026, 12, 9, 12, 0)
        assertEquals("0:00:00", StreamInfoFormat.uptime(now, now))
    }

    @Test
    fun uptimeHoursMinutesSeconds() {
        val start = berlin(2026, 12, 9, 10, 0)
        assertEquals("1:02:05", StreamInfoFormat.uptime(start, start.plusSeconds(3725)))
    }

    @Test
    fun uptimeOver24Hours() {
        val start = berlin(2026, 12, 8, 10, 0)
        assertEquals("25:00:00", StreamInfoFormat.uptime(start, start.plusSeconds(90000)))
    }

    @Test
    fun futureStartCountsAsZero() {
        val now = berlin(2026, 12, 9, 12, 0)
        assertEquals("0:00:00", StreamInfoFormat.uptime(now.plusSeconds(3600), now))
    }

    @Test
    fun sameDayStartTime() {
        val start = berlin(2026, 12, 9, 10, 0)
        val now = berlin(2026, 12, 9, 12, 0)
        assertEquals("10:00", StreamInfoFormat.startTime(start, now, zone))
    }

    @Test
    fun previousDayStartTime() {
        val start = berlin(2026, 12, 8, 10, 0)
        val now = berlin(2026, 12, 9, 12, 0)
        assertEquals("yesterday 10:00", StreamInfoFormat.startTime(start, now, zone))
    }

    @Test
    fun olderStartTime() {
        val start = berlin(2026, 12, 7, 10, 0)
        val now = berlin(2026, 12, 9, 12, 0)
        assertEquals("7 Dec, 10:00", StreamInfoFormat.startTime(start, now, zone))
    }

    @Test
    fun midnightCrossingUsesLocalDate() {
        // 2026-12-08T23:00Z is 09 Dec 00:00 in Berlin, so the same local day as now
        val start = Instant.parse("2026-12-08T23:00:00Z")
        val now = Instant.parse("2026-12-09T01:00:00Z")
        assertEquals("00:00", StreamInfoFormat.startTime(start, now, zone))
    }

    @Test
    fun liveSinceFormatsUptimeAndStart() {
        val start = berlin(2026, 12, 9, 10, 0)
        val now = start.plusSeconds(3725) // Berlin time 11:02:05
        val info = StreamInfo(title = "T", startedAt = start, live = true)
        assertEquals("Live for 1:02:05 (started 10:00)", StreamInfoFormat.liveSince(info, now, zone))
    }

    @Test
    fun liveSinceIsNullWithoutInfo() {
        assertNull(StreamInfoFormat.liveSince(null, berlin(2026, 12, 9, 12, 0), zone))
    }

    @Test
    fun liveSinceIsNullWhenNotLive() {
        val info = StreamInfo(startedAt = berlin(2026, 12, 9, 10, 0), live = false)
        assertNull(StreamInfoFormat.liveSince(info, berlin(2026, 12, 9, 12, 0), zone))
    }

    @Test
    fun liveSinceIsNullWithoutStartedAt() {
        val info = StreamInfo(live = true)
        assertNull(StreamInfoFormat.liveSince(info, berlin(2026, 12, 9, 12, 0), zone))
    }
}
