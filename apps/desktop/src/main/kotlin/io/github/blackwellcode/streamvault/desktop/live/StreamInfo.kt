package io.github.blackwellcode.streamvault.desktop.live

import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

/** Stream info according to `GET /api/twitch/stream/<login>`; empty texts or null = not provided by the server. */
data class StreamInfo(
    val title: String = "",
    val game: String = "",
    val viewers: Int? = null,
    /** Stream start according to Twitch, or the start of the recording if one is running. */
    val startedAt: Instant? = null,
    val live: Boolean = false,
    /** StreamVault is currently recording the channel. */
    val recording: Boolean = false,
)

/** Pure helper functions without network access, so they can be tested with unit tests. */
object StreamInfoParsing {
    /**
     * Reads the response from `/api/twitch/stream/<login>`.
     * Returns null if `ok` is missing/false or no `stream` object is contained.
     * Times without a zone are read as local time [zone], as in the website's browser.
     */
    fun parse(body: String, zone: ZoneId = ZoneId.systemDefault()): StreamInfo? {
        val root = JSONObject(body)
        if (!root.optBoolean("ok", false)) return null
        val stream = root.optJSONObject("stream") ?: return null
        return StreamInfo(
            title = stream.text("title").orEmpty(),
            game = stream.text("game_name").orEmpty(),
            viewers = if (stream.has("viewer_count") && !stream.isNull("viewer_count")) {
                stream.optInt("viewer_count", -1).takeIf { it >= 0 }
            } else {
                null
            },
            startedAt = parseInstant(stream.opt("started_at"), zone),
            live = stream.optBoolean("is_live", false),
            recording = stream.optBoolean("recording", false),
        )
    }

    /**
     * Timestamp from ISO text (with `Z`, with offset or without zone) or Unix time (seconds,
     * interpreted as milliseconds from 10^11). Unusable values yield null.
     */
    fun parseInstant(raw: Any?, zone: ZoneId = ZoneId.systemDefault()): Instant? {
        if (raw == null || raw == JSONObject.NULL) return null
        if (raw is Number) return epochInstant(raw.toDouble())
        val text = raw.toString().trim()
        if (text.isEmpty() || text == "null") return null
        text.toDoubleOrNull()?.let { return epochInstant(it) }
        val iso = text.replace(' ', 'T')
        return try {
            Instant.parse(iso)
        } catch (_: DateTimeParseException) {
            try {
                OffsetDateTime.parse(iso).toInstant()
            } catch (_: DateTimeParseException) {
                try {
                    LocalDateTime.parse(iso).atZone(zone).toInstant()
                } catch (_: DateTimeParseException) {
                    null
                }
            }
        }
    }

    private fun epochInstant(value: Double): Instant? {
        if (!value.isFinite() || value <= 0.0) return null
        val millis = if (value >= 1e11) value.toLong() else (value * 1000.0).toLong()
        return Instant.ofEpochMilli(millis)
    }

    private fun JSONObject.text(key: String): String? =
        if (isNull(key)) null else optString(key).trim().takeUnless { it.isEmpty() || it == "null" }
}

/** Formatting of uptime and start times for the player bar. */
object StreamInfoFormat {
    private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
    private val DAY_TIME = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.US)

    /** Uptime since [startedAt] as h:mm:ss; a start in the future (clock drift) counts as 0. */
    fun uptime(startedAt: Instant, now: Instant): String {
        val total = Duration.between(startedAt, now).seconds.coerceAtLeast(0L)
        return String.format(Locale.US, "%d:%02d:%02d", total / 3600, (total % 3600) / 60, total % 60)
    }

    /** Start time: today "HH:mm", yesterday "yesterday HH:mm", otherwise "d MMM, HH:mm" (time zone [zone]). */
    fun startTime(startedAt: Instant, now: Instant, zone: ZoneId = ZoneId.systemDefault()): String {
        val start = startedAt.atZone(zone)
        val today: LocalDate = now.atZone(zone).toLocalDate()
        return when (start.toLocalDate()) {
            today -> TIME.format(start)
            today.minusDays(1) -> "yesterday " + TIME.format(start)
            else -> DAY_TIME.format(start)
        }
    }

    /** Text "Live for 1:23:45 (started 10:00)" or null if not live or without a start time. */
    fun liveSince(info: StreamInfo?, now: Instant, zone: ZoneId = ZoneId.systemDefault()): String? {
        val start = info?.startedAt ?: return null
        if (!info.live) return null
        return "Live for ${uptime(start, now)} (started ${startTime(start, now, zone)})"
    }
}
