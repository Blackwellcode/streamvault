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
 * Loads the admin overview including users and groups and runs admin actions. Reloads after each action
 * so the display matches the server state. [onLoggedOut] reports an expired session.
 */
class AdminViewModel(
    private val client: AdminClient,
    private val onLoggedOut: () -> Unit,
    private val vodLoader: VodLoader? = null,
    /** After each VOD action; the VOD is included if it no longer exists under that name. */
    private val onVodsChanged: (gone: Vod?) -> Unit = {},
    /** After a successful change to an archive that the library shows (channels, images, visibility). */
    private val onArchivesChanged: () -> Unit = {},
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
            if (endsSession(users)) return@launch
            val groups = client.groups()
            if (endsSession(groups)) return@launch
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
        }
    }

    /** Session or admin rights lost between two requests; any other failure only becomes a message. */
    private fun endsSession(r: AdminResult<*>): Boolean =
        (r is AdminResult.LoggedOut || r is AdminResult.Forbidden) && handleFailure(r)

    /** true if loading ends here (signed out, not an admin, no patch). */
    private fun handleFailure(r: AdminResult<*>): Boolean {
        when (r) {
            AdminResult.LoggedOut -> {
                clear()
                onLoggedOut()
            }
            AdminResult.NotSupported -> _state.update { it.copy(loading = false, notSupported = true, error = null) }
            // Permissions revoked: stop showing already loaded data (users, sign-ins, VODs) as well.
            AdminResult.Forbidden -> {
                vodJob?.cancel()
                _state.update { AdminUiState(busyAction = it.busyAction, error = "This account is not an admin.") }
            }
            else -> return false
        }
        return true
    }

    fun dismissResult() = _state.update { it.copy(lastResult = null) }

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

    // ---- Actions --------------------------------------

    fun stopRecording(archive: String) = post("Stop recording", listOf("stop_recording", archive))
    fun approveUser(username: String) = post("Approve user", listOf("admin", "users", "approve", username))
    fun denyUser(username: String) = post("Reject user", listOf("admin", "users", "deny", username))

    /** Empty [archive]: the server uses the channel name. */
    fun addChannel(channel: String, archive: String, record: Boolean, onSuccess: () -> Unit = {}) = archivePost(
        "Add channel",
        listOf("channels", "add"),
        mapOf(
            "channel" to channel.trim(),
            "archive_name" to archive.trim(),
            "mode" to if (record) "record" else "live_only",
        ),
        onSuccess,
    )
    fun removeSource(source: String) = archivePost("Remove source", listOf("channels", "remove", source))
    fun restartRecorder() = run("Restart recording service") { client.post(listOf("channels", "restart"), slow = true) }
    fun setSourceRecord(source: String, enabled: Boolean) =
        post("Change recording", listOf("channels", "source_record", source), mapOf("enabled" to if (enabled) "1" else "0"))

    /** The server only accepts the request; it does not say here whether the stream is running. */
    fun liveStart(source: String) = run("Start live stream", done = "Live start for $source requested.") {
        client.post(listOf("live", "control", "start", source))
    }
    fun liveStop(source: String) = post("Stop live stream", listOf("live", "control", "stop", source))
    fun setVisibility(archive: String, adminOnly: Boolean) = archivePost(
        "Change visibility",
        listOf("streamer", archive, "visibility"),
        mapOf("visibility" to if (adminOnly) "admin" else "members"),
    )

    /** [load] reads the image only here, so actions stay locked during that time too. */
    fun uploadBanner(archive: String, load: suspend () -> ImageLoad) = run("Upload banner", onSuccess = onArchivesChanged) {
        upload(archive, "banner", mapOf("action" to "save"), load)
    }
    fun uploadAvatar(archive: String, load: suspend () -> ImageLoad) = run("Upload profile picture", onSuccess = onArchivesChanged) {
        upload(archive, "avatar", emptyMap(), load)
    }
    fun resetBanner(archive: String) =
        archivePost("Reset banner", listOf("streamer", archive, "banner", "update"), mapOf("action" to "reset"))

    private suspend fun upload(archive: String, kind: String, fields: Map<String, String>, load: suspend () -> ImageLoad) =
        when (val image = load()) {
            is ImageLoad.Failed -> AdminResult.Failed(image.message)
            is ImageLoad.Ok ->
                client.upload(listOf("streamer", archive, kind, "update"), fields, "${kind}_file", image.filename, image.mime, image.bytes)
        }

    fun saveClipSettings(settings: ClipSettings) = post(
        "Save clip settings",
        listOf("admin", "clip-settings"),
        buildMap {
            put("preroll_sec", settings.prerollSec.toString())
            put("postroll_sec", settings.postrollSec.toString())
            put("quality", settings.quality)
            put("hotkey", settings.hotkey)
            // Checkbox field: off means not sent.
            if (settings.includeAudio) put("include_audio", "1")
        },
    )
    fun createBackup() = run("Create backup") { client.post(listOf("admin", "backups", "create"), slow = true) }
    fun deleteBackup(filename: String) = post("Delete backup", listOf("admin", "backups", "delete", filename))
    fun remuxAll() = post("Remux all VODs", listOf("admin", "remux_all"))

    /** Without a group the server assigns its default group. */
    fun createUser(username: String, password: String, email: String, groupId: Long?, onSuccess: () -> Unit = {}) = json(
        "Create user",
        "POST",
        listOf("api", "admin", "users"),
        JSONObject().put("username", username.trim()).put("password", password).put("email", email.trim()).put("active", true)
            .apply { if (groupId != null) put("group_id", groupId) },
        onSuccess,
    )

    // Send only the changed field: the server leaves missing fields as they are.
    fun setUserGroup(username: String, groupId: Long) =
        json("Change group", "PUT", listOf("api", "admin", "users", username), JSONObject().put("group_id", groupId))
    fun setUserPassword(username: String, password: String, onSuccess: () -> Unit = {}) =
        json("Set password", "PUT", listOf("api", "admin", "users", username), JSONObject().put("password", password), onSuccess)
    fun deleteUser(username: String) = json("Delete user", "DELETE", listOf("api", "admin", "users", username), null)

    /** Disables or re-enables an account; the group stays as it is. */
    fun setUserActive(user: AdminUser, active: Boolean) = run(if (active) "Approve user" else "Ban user") {
        // Group from the latest loaded state, not from when the confirmation opened.
        val group = (_state.value.users.firstOrNull { it.username == user.username } ?: user).groupId
        client.json(
            "PUT",
            listOf("api", "admin", "users", user.username),
            JSONObject().put("active", active).put("group_id", group ?: JSONObject.NULL),
        )
    }

    /** [onSuccess] runs only on success; on error the input stays as entered. */
    fun banIp(ip: String, onSuccess: () -> Unit = {}) =
        post("Ban IP", listOf("admin", "ban", "manual"), mapOf("ban_ip" to ip.trim()), onSuccess)
    fun unbanIp(ip: String) = post("Remove ban", listOf("admin", "unban", ip))

    // ---- VOD management (website routes) ----------------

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
            s.copy(vodBrowser = (keep?.takeIf { it.page == page } ?: VodBrowser(archive, totalPages = keep?.totalPages ?: 1)).copy(page = page, loading = true, error = null))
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

    private fun reloadVods(gone: Vod?) {
        onVodsChanged(gone)
        val b = _state.value.vodBrowser ?: return
        loadVods(b.archive, b.page)
    }

    /** [newName] without extension; it is appended because the server otherwise treats everything after the last dot as the extension. */
    fun renameVod(vod: Vod, newName: String, onSuccess: () -> Unit = {}) = run(
        "Rename VOD",
        after = { ok -> reloadVods(vod.takeIf { ok }) },
        onSuccess = onSuccess,
    ) {
        client.post(listOf("vod", "rename", vod.channel, vod.name), mapOf("new_name" to withExtensionOf(vod.name, newName.trim())), xhr = true)
    }

    /** Changes only the title: the route leaves omitted fields (description) unchanged. */
    fun saveVodTitle(vod: Vod, title: String, onSuccess: () -> Unit = {}) = run("Save title", after = { reloadVods(null) }, onSuccess = onSuccess) {
        client.post(
            listOf("vod", "info", vod.channel, vod.name),
            mapOf("title" to title.trim()),
            xhr = true,
        )
    }

    /** Changes only the description; the title stays. */
    fun saveVodDescription(vod: Vod, description: String, onSuccess: () -> Unit = {}) = run(
        "Save description",
        after = { reloadVods(null) },
        onSuccess = onSuccess,
    ) {
        client.post(listOf("vod", "info", vod.channel, vod.name), mapOf("description" to description.trim()), xhr = true)
    }

    /** Runs in the background on the server; the VOD keeps its name. */
    fun remuxVod(vod: Vod) = post("Remux VOD", listOf("vod", "remux", vod.channel, vod.name))

    fun deleteVod(vod: Vod) = run("Delete VOD", after = { ok -> reloadVods(vod.takeIf { ok }) }) {
        client.post(listOf("vod", "delete", vod.channel, vod.name), xhr = true)
    }

    private fun withExtensionOf(oldName: String, base: String): String {
        val dot = oldName.lastIndexOf('.')
        val extension = if (dot > 0) oldName.substring(dot) else ""
        return if (base.endsWith(extension, ignoreCase = true)) base else base + extension
    }

    private fun vodError(r: ApiResult<*>): String = when (r) {
        is ApiResult.Ok -> ""
        ApiResult.Forbidden -> "No permission."
        ApiResult.NotFound -> "Archive not found."
        else -> "Could not load VODs."
    }

    private fun post(
        label: String,
        segments: List<String>,
        fields: Map<String, String> = emptyMap(),
        onSuccess: () -> Unit = {},
    ) = run(label, onSuccess = onSuccess) { client.post(segments, fields) }

    private fun json(label: String, method: String, segments: List<String>, body: JSONObject?, onSuccess: () -> Unit = {}) =
        run(label, onSuccess = onSuccess) { client.json(method, segments, body) }

    /** Form action that also changes what the library shows. */
    private fun archivePost(label: String, segments: List<String>, fields: Map<String, String> = emptyMap(), onSuccess: () -> Unit = {}) =
        post(label, segments, fields) {
            onSuccess()
            onArchivesChanged()
        }

    /** [done] is shown when the server reports success without a text of its own. */
    private fun run(
        label: String,
        done: String = "$label: done.",
        after: (ok: Boolean) -> Unit = {},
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
                is AdminResult.Ok -> ActionMessage(r.value.ok, r.value.message ?: if (r.value.ok) done else "$label failed.")
                AdminResult.LoggedOut -> null
                else -> ActionMessage(false, "$label: ${describe(r)}")
            }
            _state.update { it.copy(busyAction = null, lastResult = message) }
            if (r is AdminResult.LoggedOut) {
                actionJob = null
                clear()
                onLoggedOut()
            } else {
                val ok = r is AdminResult.Ok && r.value.ok
                if (ok) onSuccess()
                refresh()
                after(ok)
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
