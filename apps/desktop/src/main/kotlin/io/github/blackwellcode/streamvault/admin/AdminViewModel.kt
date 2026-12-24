package io.github.blackwellcode.streamvault.admin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import io.github.blackwellcode.streamvault.data.ApiResult
import io.github.blackwellcode.streamvault.data.Vod
import io.github.blackwellcode.streamvault.data.VodPage
import java.io.File

data class AdminUiState(
    val loading: Boolean = false,
    val overview: AdminOverview? = null,
    val users: List<AdminUser> = emptyList(),
    val groups: List<AdminGroup> = emptyList(),
    /** Error while loading; null on success. */
    val error: String? = null,
    /** Server does not have the admin patch yet. */
    val notSupported: Boolean = false,
    /** Label of the running action; actions are disabled while it runs. */
    val busyAction: String? = null,
    /** Message from the last action. */
    val lastResult: ActionMessage? = null,
    /** Open VOD management for an archive, otherwise null. */
    val vodBrowser: VodBrowser? = null,
)

data class ActionMessage(val ok: Boolean, val text: String)

/** VOD list of an archive in management; [page] starts at 1. */
data class VodBrowser(
    val archive: String,
    val page: Int = 1,
    val totalPages: Int = 1,
    val vods: List<Vod> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
)

/** Loads a page of VODs for an archive (newest first); in the app `StreamVaultClient.channelVods`. */
fun interface VodLoader {
    suspend fun load(archive: String, page: Int): ApiResult<VodPage>
}

/**
 * Loads the admin overview including users and runs admin actions. Reloads after each action
 * so the display matches the server state. [onLoggedOut] reports an expired session.
 */
class AdminViewModel(
    private val client: AdminClient,
    private val onLoggedOut: () -> Unit,
    private val vodLoader: VodLoader? = null,
    /** After every VOD action (e.g. discarding the search index). */
    private val onVodsChanged: () -> Unit = {},
) : ViewModel() {

    private val _state = MutableStateFlow(AdminUiState())
    val state: StateFlow<AdminUiState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var vodJob: Job? = null
    private var actionJob: Job? = null

    fun refresh() {
        loadJob?.cancel()
        _state.update { it.copy(loading = true) }
        loadJob = viewModelScope.launch {
            val overview = client.overview()
            if (handleFailure(overview)) return@launch
            val users = client.users()
            val groups = client.groups()
            _state.update {
                it.copy(
                    loading = false,
                    overview = (overview as? AdminResult.Ok)?.value ?: it.overview,
                    users = (users as? AdminResult.Ok)?.value ?: it.users,
                    groups = (groups as? AdminResult.Ok)?.value ?: it.groups,
                    error = listOf(overview, users, groups).firstNotNullOfOrNull(::describe),
                    notSupported = false,
                )
            }
            if (users is AdminResult.LoggedOut || groups is AdminResult.LoggedOut) {
                clear()
                onLoggedOut()
            }
        }
    }

    /** true if loading ends here (signed out, not an admin, no patch). */
    private fun handleFailure(r: AdminResult<*>): Boolean {
        when (r) {
            AdminResult.LoggedOut -> {
                clear()
                onLoggedOut()
            }
            AdminResult.NotSupported -> _state.update { it.copy(loading = false, notSupported = true, error = null) }
            AdminResult.Forbidden ->
                _state.update { it.copy(loading = false, error = "This account is not an admin.") }
            else -> return false
        }
        return true
    }

    fun dismissResult() = _state.update { it.copy(lastResult = null) }

    fun showActionError(message: String) = _state.update { it.copy(lastResult = ActionMessage(false, message)) }

    /**
     * Clears all admin data (login logs, token). Call on sign out so
     * nothing from the previous account remains in memory after switching accounts.
     */
    fun clear() {
        loadJob?.cancel()
        vodJob?.cancel()
        actionJob?.cancel()
        client.forgetSession()
        _state.value = AdminUiState()
    }

    // ---- Actions ---------------------------------------

    /** [onSuccess] runs only on success (clearing the form); on error the inputs remain. */
    fun addChannel(
        channel: String,
        archive: String,
        recordMode: Boolean,
        onSuccess: () -> Unit = {},
    ) = post(
        "Add channel",
        listOf("channels", "add"),
        mapOf(
            "channel" to channel.trim(),
            "archive_name" to archive.trim(),
            "mode" to if (recordMode) "record" else "live_only",
        ),
        onSuccess,
    )

    fun removeSource(source: String) = post("Remove source", listOf("channels", "remove", source))
    fun restartRecorder() = post("Reload recording service", listOf("channels", "restart"))
    fun setSourceRecord(source: String, enabled: Boolean) =
        post("Toggle recording", listOf("channels", "source_record", source), mapOf("enabled" to flag(enabled)))
    fun stopRecording(archive: String) = post("Stop recording", listOf("stop_recording", archive))
    fun liveStart(channel: String) = post("Start live stream", listOf("live", "control", "start", channel))
    fun liveStop(channel: String) = post("Stop live stream", listOf("live", "control", "stop", channel))
    fun setVisibility(archive: String, adminOnly: Boolean) = post(
        "Visibility",
        listOf("streamer", archive, "visibility"),
        mapOf("visibility" to if (adminOnly) "admin" else "members"),
    )

    fun approveUser(username: String) = post("Approve user", listOf("admin", "users", "approve", username))
    fun denyUser(username: String) = post("Reject user", listOf("admin", "users", "deny", username))

    fun createUser(
        username: String,
        password: String,
        email: String,
        groupId: Long?,
        onSuccess: () -> Unit = {},
    ) = json(
        "Create user",
        "POST",
        listOf("api", "admin", "users"),
        JSONObject()
            .put("username", username.trim())
            .put("password", password)
            .put("email", email.trim())
            .put("active", true)
            .apply { if (groupId != null) put("group_id", groupId) },
        onSuccess,
    )

    fun updateUser(username: String, active: Boolean, groupId: Long?, newPassword: String?, onSuccess: () -> Unit = {}) = json(
        "Save user",
        "PUT",
        listOf("api", "admin", "users", username),
        JSONObject()
            .put("active", active)
            .put("group_id", groupId ?: JSONObject.NULL)
            .apply { if (!newPassword.isNullOrEmpty()) put("password", newPassword) },
        onSuccess,
    )

    fun deleteUser(username: String) = json("Delete user", "DELETE", listOf("api", "admin", "users", username), null)

    fun banIp(ip: String, onSuccess: () -> Unit = {}) =
        post("Ban IP", listOf("admin", "ban", "manual"), mapOf("ban_ip" to ip.trim()), onSuccess)
    fun unbanIp(ip: String) = post("Remove ban", listOf("admin", "unban", ip))

    fun saveClipSettings(current: ClipSettings, prerollSec: Int, postrollSec: Int, quality: String, includeAudio: Boolean) =
        post(
            "Clip settings",
            listOf("admin", "clip-settings"),
            buildMap {
                put("preroll_sec", prerollSec.toString())
                put("postroll_sec", postrollSec.toString())
                put("quality", quality)
                // Field of the website; the desktop app does not change it.
                put("hotkey", current.hotkey)
                if (includeAudio) put("include_audio", "1")
            },
        )

    fun createBackup() = post("Create backup", listOf("admin", "backups", "create"))
    fun deleteBackup(filename: String) = post("Delete backup", listOf("admin", "backups", "delete", filename))
    fun remuxAll() = post("Remux all", listOf("admin", "remux_all"))

    // ---- VOD management and uploads (website routes, see docs/DECISIONS.md) -------------

    val canManageVods: Boolean get() = vodLoader != null

    fun openVods(archive: String) = loadVods(archive, 1)
    fun closeVods() {
        vodJob?.cancel()
        _state.update { it.copy(vodBrowser = null) }
    }

    fun vodPage(page: Int) {
        val b = _state.value.vodBrowser ?: return
        if (page < 1 || page > b.totalPages) return
        loadVods(b.archive, page)
    }

    private fun loadVods(archive: String, page: Int) {
        val loader = vodLoader ?: return
        vodJob?.cancel()
        _state.update { s ->
            val keep = s.vodBrowser?.takeIf { it.archive == archive }
            s.copy(vodBrowser = (keep ?: VodBrowser(archive)).copy(page = page, loading = true, error = null))
        }
        vodJob = viewModelScope.launch {
            var stepBack = false
            val r = loader.load(archive, page)
            if (r is ApiResult.LoggedOut) {
                clear()
                onLoggedOut()
                return@launch
            }
            _state.update { s ->
                val b = s.vodBrowser?.takeIf { it.archive == archive } ?: return@update s
                s.copy(
                    vodBrowser = when (r) {
                        // Last page became empty (e.g. after deleting): go back one page.
                        is ApiResult.Ok -> if (r.value.vods.isEmpty() && page > 1) {
                            stepBack = true
                            b
                        } else b.copy(
                            page = r.value.page,
                            totalPages = r.value.totalPages.coerceAtLeast(1),
                            vods = r.value.vods,
                            loading = false,
                        )
                        else -> b.copy(loading = false, error = vodError(r))
                    },
                )
            }
            if (stepBack) loadVods(archive, page - 1)
        }
    }

    private fun reloadVods() {
        onVodsChanged()
        val b = _state.value.vodBrowser ?: return
        loadVods(b.archive, b.page)
    }

    /** [onSuccess] closes the form; on error it stays open with its input. */
    fun renameVod(vod: Vod, newName: String, onSuccess: () -> Unit = {}) = run("Rename VOD", after = ::reloadVods, onSuccess = onSuccess) {
        client.post(listOf("vod", "rename", vod.channel, vod.name), mapOf("new_name" to newName.trim()), xhr = true)
    }

    /**
     * Saves the title and, if not null, the description. The route changes only sent
     * fields; the app does not know the old description and therefore leaves it unchanged if none is entered.
     */
    fun saveVodInfo(
        vod: Vod,
        title: String,
        description: String?,
        onSuccess: () -> Unit = {},
    ) = run("Save VOD info", after = ::reloadVods, onSuccess = onSuccess) {
        client.post(
            listOf("vod", "info", vod.channel, vod.name),
            buildMap {
                put("title", title.trim())
                if (description != null) put("description", description.trim())
            },
            xhr = true,
        )
    }

    fun remuxVod(vod: Vod, reencodeAudio: Boolean) = run("Remux VOD", after = ::reloadVods) {
        client.post(
            listOf("vod", "remux", vod.channel, vod.name),
            if (reencodeAudio) mapOf("reencode_audio" to "1") else emptyMap(),
        )
    }

    fun deleteVod(vod: Vod) = run("Delete VOD", after = ::reloadVods) {
        client.post(listOf("vod", "delete", vod.channel, vod.name), xhr = true)
    }

    fun uploadBanner(archive: String, file: File) = run("Upload banner") {
        client.upload(listOf("streamer", archive, "banner", "update"), mapOf("action" to "save"), "banner_file", file)
    }

    fun resetBanner(archive: String) = post("Reset banner", listOf("streamer", archive, "banner", "update"), mapOf("action" to "reset"))

    fun uploadAvatar(archive: String, file: File) = run("Upload profile picture") {
        client.upload(listOf("streamer", archive, "avatar", "update"), emptyMap(), "avatar_file", file)
    }

    private fun vodError(r: ApiResult<*>): String = when (r) {
        is ApiResult.Ok -> ""
        ApiResult.Forbidden -> "No permission."
        ApiResult.NotFound -> "Archive not found."
        else -> "Could not load VODs."
    }

    private fun flag(enabled: Boolean) = if (enabled) "1" else "0"

    private fun post(
        label: String,
        segments: List<String>,
        fields: Map<String, String> = emptyMap(),
        onSuccess: () -> Unit = {},
    ) = run(label, onSuccess = onSuccess) { client.post(segments, fields) }

    private fun json(
        label: String,
        method: String,
        segments: List<String>,
        body: JSONObject?,
        onSuccess: () -> Unit = {},
    ) = run(label, onSuccess = onSuccess) { client.json(method, segments, body) }

    private fun run(
        label: String,
        after: () -> Unit = {},
        onSuccess: () -> Unit = {},
        call: suspend () -> AdminResult<ActionOutcome>,
    ) {
        if (_state.value.busyAction != null) return
        _state.update { it.copy(busyAction = label, lastResult = null) }
        actionJob = viewModelScope.launch {
            // Release even on unexpected exception, otherwise the admin section stays locked until restart.
            val r = try {
                call()
            } finally {
                _state.update { it.copy(busyAction = null) }
            }
            val message = when (r) {
                is AdminResult.Ok -> ActionMessage(r.value.ok, r.value.message ?: if (r.value.ok) "$label: done." else "$label failed.")
                AdminResult.LoggedOut -> null
                else -> ActionMessage(false, "$label: ${describe(r)}")
            }
            _state.update { it.copy(busyAction = null, lastResult = message) }
            if (r is AdminResult.LoggedOut) {
                actionJob = null
                clear()
                onLoggedOut()
            } else {
                if (r is AdminResult.Ok && r.value.ok) onSuccess()
                refresh()
                after()
            }
        }
    }

    private fun describe(r: AdminResult<*>): String? = when (r) {
        is AdminResult.Ok -> null
        AdminResult.LoggedOut -> "Not signed in."
        AdminResult.Forbidden -> "No permission."
        AdminResult.NotSupported -> "Server does not support the app's admin API yet."
        is AdminResult.Failed -> r.message
    }
}
