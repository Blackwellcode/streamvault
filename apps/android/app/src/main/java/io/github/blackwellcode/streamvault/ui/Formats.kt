package io.github.blackwellcode.streamvault.ui

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Duration as h:mm:ss (even when under an hour). */
internal fun formatDuration(durationSec: Long): String {
    val total = durationSec.coerceAtLeast(0L)
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    val seconds = total % 60
    return String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
}

/** Recording timestamp (Unix seconds) as dd.MM.yyyy HH:mm in the device time zone; empty without a timestamp (≤ 0). */
internal fun formatRecordedTs(recordedTs: Long): String =
    if (recordedTs <= 0L) "" else SimpleDateFormat("d MMM yyyy, HH:mm", Locale.US).format(Date(recordedTs * 1000L))

/** 1 → "1 VOD", 12 → "12 VODs". */
internal fun formatVodCount(count: Int): String = if (count == 1) "1 VOD" else "$count VODs"

/** Viewer count with thousands separator; 1234 → "1,234 viewers". */
internal fun formatViewers(count: Int?): String =
    if (count == null) "—" else String.format(Locale.US, "%,d viewers", count)

/** 1 → "1 recording", 4 → "4 recordings". */
internal fun formatRecordingCount(count: Int): String = if (count == 1) "1 recording" else "$count recordings"

/** Number only with thousands separator; 1234 → "1,234". */
internal fun formatCount(count: Int): String = String.format(Locale.US, "%,d", count)

/** One part of a metadata line; [highlight] = in channel color (channel, game). */
internal data class MetaPart(val text: String, val highlight: Boolean = false)

/** Metadata line of a VOD card: channel · date · game; empty parts are omitted. */
internal fun vodMetaParts(channel: String?, date: String, game: String?): List<MetaPart> = buildList {
    channel?.takeIf { it.isNotBlank() }?.let { add(MetaPart(it, highlight = true)) }
    if (date.isNotBlank()) add(MetaPart(date))
    game?.takeIf { it.isNotBlank() }?.let { add(MetaPart(it, highlight = true)) }
}

/** Metadata line in the player: game · viewers (live) or game · date (VOD); empty parts are omitted. */
internal fun playerMetaParts(game: String?, detail: String?): List<MetaPart> = buildList {
    game?.takeIf { it.isNotBlank() }?.let { add(MetaPart(it, highlight = true)) }
    detail?.takeIf { it.isNotBlank() }?.let { add(MetaPart(it)) }
}
