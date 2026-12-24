package io.github.blackwellcode.streamvault.admin

/** Result of an admin call. */
sealed interface AdminResult<out T> {
    data class Ok<T>(val value: T) : AdminResult<T>

    /** Session expired or not signed in. */
    data object LoggedOut : AdminResult<Nothing>

    /** Signed in, but not an admin. */
    data object Forbidden : AdminResult<Nothing>

    /** Server does not support the app's admin API yet (patch not applied). */
    data object NotSupported : AdminResult<Nothing>

    data class Failed(val message: String) : AdminResult<Nothing>
}

/** Response of an admin action: [ok] = no error message, [message] = server message. */
data class ActionOutcome(val ok: Boolean, val message: String?)

data class AdminOverview(
    val failed: List<String>,
    val load: List<Double>,
    val cpu: String,
    val ramPct: Int,
    val diskPct: Int,
    val storage: StorageInfo?,
    val taskQueue: TaskQueue,
    val recordingHealth: List<RecordingRow>,
    val recentErrors: List<TaskErrorRow>,
    val bans: List<String>,
    val loginLogs: List<LoginLogRow>,
    val archives: List<ArchiveRow>,
    val clipSettings: ClipSettings,
    val backups: List<BackupRow>,
)

data class StorageInfo(val totalStr: String, val freeStr: String, val pct: Int)

data class TaskQueue(val totalActive: Int, val tasks: List<TaskRow>, val error: String)

data class TaskRow(
    val id: Long,
    val type: String,
    val status: String,
    val label: String,
    val attempts: Int,
    val error: String,
    val age: String,
)

data class RecordingRow(
    val name: String,
    val status: String,
    val statusLabel: String,
    val filename: String,
    val sizeStr: String,
    val updatedAge: String,
    val fresh: Boolean,
    val viewers: Int,
    val title: String,
    val category: String,
    val statusMessage: String,
)

data class TaskErrorRow(val type: String, val status: String, val error: String, val age: String)

data class LoginLogRow(val ip: String, val username: String, val success: Boolean, val ts: Long)

data class ArchiveRow(val archive: String, val sources: List<SourceRow>)

data class SourceRow(
    val name: String,
    val platform: String,
    val record: Boolean,
    val live: Boolean,
    val recording: Boolean,
    val sourceUrl: String,
)

data class ClipSettings(
    val prerollSec: Int,
    val postrollSec: Int,
    val hotkey: String,
    val quality: String,
    val includeAudio: Boolean,
)

data class BackupRow(val filename: String, val sizeStr: String, val dateStr: String, val onDisk: Boolean)

data class AdminGroup(val id: Long, val name: String, val description: String, val memberCount: Int)

data class AdminUser(
    val username: String,
    val email: String,
    val role: String,
    val active: Boolean,
    val groupId: Long?,
    val groupName: String,
    val isSystemAdmin: Boolean,
    val lastSeenAt: Long,
    val lastLoginAt: Long,
)
