package io.github.blackwellcode.streamvault.ui

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import io.github.blackwellcode.streamvault.live.LiveAlertEntry

private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
private val DAY_TIME = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.US)

private fun Long.at(zone: ZoneId): ZonedDateTime = Instant.ofEpochMilli(this).atZone(zone)

/** Next 8:00 AM after [now]. */
internal fun nextMorning(now: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
    val local = now.at(zone)
    val today = local.toLocalDate().atTime(LocalTime.of(8, 0)).atZone(zone)
    val next = if (today.isAfter(local)) today else local.toLocalDate().plusDays(1).atTime(8, 0).atZone(zone)
    return next.toInstant().toEpochMilli()
}

/** Today as “21:30”, otherwise with the date. */
internal fun pauseEndText(until: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    "${clockText(until, now, zone)}"

/** “21:30” or “22.12., 21:30”, with “no alert” appended during pause and quiet hours. */
internal fun alertTimeText(entry: LiveAlertEntry, now: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    clockText(entry.at, now, zone) + if (entry.silent) " · no alert" else ""

private fun clockText(at: Long, now: Long, zone: ZoneId): String {
    val time = at.at(zone)
    return (if (time.toLocalDate() == now.at(zone).toLocalDate()) TIME else DAY_TIME).format(time)
}
