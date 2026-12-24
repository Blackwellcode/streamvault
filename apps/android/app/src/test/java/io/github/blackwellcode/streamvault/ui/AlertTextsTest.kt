package io.github.blackwellcode.streamvault.ui

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.blackwellcode.streamvault.live.LiveAlertEntry

/** Texts and times for live alerts in Europe/Berlin. */
class AlertTextsTest {

    private val berlin = ZoneId.of("Europe/Berlin")

    private fun ms(isoUtc: String): Long = Instant.parse(isoUtc).toEpochMilli()

    @Test
    fun nextMorningHandlesBeforeAtAndAfterEight() {
        val todayEight = ms("2026-12-23T07:00:00Z")
        val tomorrowEight = ms("2026-12-24T07:00:00Z")

        assertEquals(todayEight, nextMorning(ms("2026-12-23T06:59:59.999Z"), berlin))
        assertEquals(tomorrowEight, nextMorning(todayEight, berlin))
        assertEquals(tomorrowEight, nextMorning(ms("2026-12-23T07:00:01Z"), berlin))
    }

    @Test
    fun nextMorningCrossesDstTransitions() {
        // Daylight saving time starts on 29 March 2026 (CET +01:00 -> CEST +02:00).
        assertEquals(ms("2026-03-29T06:00:00Z"), nextMorning(ms("2026-03-28T22:00:00Z"), berlin))
        assertEquals(ms("2026-03-29T06:00:00Z"), nextMorning(ms("2026-03-29T00:30:00Z"), berlin))
        // Standard time starts on 25.10.2026 (CEST +02:00 -> CET +01:00).
        assertEquals(ms("2026-10-25T07:00:00Z"), nextMorning(ms("2026-10-24T20:00:00Z"), berlin))
    }

    @Test
    fun pauseEndTextUsesLocalDayInBerlin() {
        val now = ms("2026-12-23T20:30:00Z") // 23 Dec, 21:30 CET
        assertEquals("23:55", pauseEndText(ms("2026-12-23T22:55:00Z"), now, berlin))
        // Same UTC day (23 Dec), already 24 Dec in Berlin.
        assertEquals("24 Dec, 00:30", pauseEndText(ms("2026-12-23T23:30:00Z"), now, berlin))
    }

    @Test
    fun alertTimeTextCoversSameDayOtherDayAndSilentFlag() {
        val now = ms("2026-12-23T20:30:00Z")
        val sameDay = ms("2026-12-23T19:15:00Z")
        val prevDay = ms("2026-12-22T20:30:00Z")

        assertEquals("20:15", alertTimeText(LiveAlertEntry("anna", "Anna", sameDay, silent = false), now, berlin))
        assertEquals("20:15 · no alert", alertTimeText(LiveAlertEntry("anna", "Anna", sameDay, silent = true), now, berlin))
        assertEquals("22 Dec, 21:30", alertTimeText(LiveAlertEntry("anna", "Anna", prevDay, silent = false), now, berlin))
        assertEquals("22 Dec, 21:30 · no alert", alertTimeText(LiveAlertEntry("anna", "Anna", prevDay, silent = true), now, berlin))
    }
}
