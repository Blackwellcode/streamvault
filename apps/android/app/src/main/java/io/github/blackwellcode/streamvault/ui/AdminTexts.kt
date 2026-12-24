package io.github.blackwellcode.streamvault.ui

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import io.github.blackwellcode.streamvault.admin.AdminUser
import io.github.blackwellcode.streamvault.admin.ArchiveRow
import io.github.blackwellcode.streamvault.admin.TaskRow

private const val MAX_TASKS = 12
internal const val MAX_LOGINS = 20

/** Shortest password the server accepts; it strips spaces at the edges. */
internal const val MIN_PASSWORD = 8
private const val FORBIDDEN_NAME_CHARS = "/\\:*?\"<>|"
private val DATE_TIME = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.US)

internal enum class GaugeLevel { Ok, High, Full }

internal fun gaugeLevel(pct: Int): GaugeLevel = when {
    pct >= 90 -> GaugeLevel.Full
    pct >= 75 -> GaugeLevel.High
    else -> GaugeLevel.Ok
}

/** Never signed in: a new account waiting for approval, not one banned later. */
internal val AdminUser.neverSeen: Boolean get() = lastLoginAt <= 0 && lastSeenAt <= 0

internal fun pendingUsers(users: List<AdminUser>): List<AdminUser> = users.filter { !it.active && !it.isSystemAdmin && it.neverSeen }

internal fun userDetails(u: AdminUser, zone: ZoneId = ZoneId.systemDefault()): String = listOf(
    when {
        u.isSystemAdmin -> "Main admin"
        u.active -> "Active"
        u.neverSeen -> "Pending approval"
        else -> "Banned"
    },
    u.groupName,
    if (u.lastSeenAt > 0) "last seen ${dateTimeText(u.lastSeenAt, zone)}" else "",
).filter(String::isNotBlank).joinToString(" · ")

/** Timestamp in seconds formatted as “23 Dec 2026, 21:30”. */
internal fun dateTimeText(seconds: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    DATE_TIME.format(Instant.ofEpochSecond(seconds).atZone(zone))

/** Running and queued tasks first. */
internal fun visibleTasks(tasks: List<TaskRow>): List<TaskRow> =
    tasks.sortedBy { taskStatusLabel(it.status) !in setOf("running", "waiting") }.take(MAX_TASKS)

/** Human-readable server task status; unknown values pass through unchanged. */
internal fun taskStatusLabel(status: String): String = when (status.lowercase(Locale.ROOT)) {
    "completed", "done", "success" -> "done"
    "running", "processing", "active" -> "running"
    "pending", "queued", "waiting" -> "waiting"
    "failed", "error" -> "Error"
    "cancelled", "canceled" -> "cancelled"
    else -> status
}

internal fun taskTypeLabel(type: String): String = when (type) {
    "thumbnail" -> "Thumbnail"
    "remux_vod" -> "Conversion"
    else -> type.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

/** "pixelharbor / pixelharbor_tw_….mp4" → "pixelharbor_tw_….mp4": the filename already names the channel. */
internal fun taskFile(task: TaskRow): String {
    val parts = task.label.split(" / ", limit = 2)
    return if (parts.size == 2 && parts[1].startsWith("${parts[0].trimEnd('_')}_", ignoreCase = true)) parts[1] else task.label
}

internal fun isValidNewPassword(password: String): Boolean = password.trim().length >= MIN_PASSWORD

/** Consequence of a restart, naming the archives that are recording right now. */
internal fun restartText(archives: List<ArchiveRow>): String {
    val running = archives.filter { a -> a.sources.any { it.recording } }.map { it.archive }
    val now = if (running.isEmpty()) "" else " Recording now: ${running.joinToString()}."
    return "Recorder and worker will restart; running recordings will be interrupted.$now"
}

internal fun isValidVodBaseName(name: String): Boolean {
    val n = name.trim()
    return n.isNotEmpty() && n != "." && n != ".." && n.none { it in FORBIDDEN_NAME_CHARS || it.isISOControl() }
}
