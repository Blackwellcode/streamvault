package io.github.blackwellcode.streamvault

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import io.github.blackwellcode.streamvault.data.ApiResult
import io.github.blackwellcode.streamvault.data.ClipDeleteResult
import io.github.blackwellcode.streamvault.data.ServerClip

/** State of the clips overview; [clips] null = never loaded. */
data class ClipsUiState(
    val clips: List<ServerClip>? = null,
    val canDelete: Boolean = false,
    val refreshing: Boolean = false,
    /** Error while loading the list. */
    val error: String? = null,
    /** Short message after an action (e.g. deletion failed); the UI acknowledges it. */
    val notice: String? = null,
    /** Session expired: the UI shows the sign-in screen. */
    val loggedOut: Boolean = false,
) {
    /** Reload begins: without a list, an old error gives way to the spinner; otherwise the error card stays visible. */
    fun refreshStarted(): ClipsUiState = copy(refreshing = true, error = if (clips == null) null else error)
}

/** Loads all server clips (`/api/app/clips`) and deletes individual ones (admins only). */
class ClipsViewModel(app: Application) : AndroidViewModel(app) {
    private val client = (app as StreamVaultApp).client
    private val _state = MutableStateFlow(ClipsUiState())
    val state: StateFlow<ClipsUiState> = _state.asStateFlow()
    private var loadJob: Job? = null

    /** Increments on every [reset]; a deletion from before that must not touch the new account's state. */
    private var session = 0

    /** Clips currently being deleted or already deleted: an older load result will not bring them back. */
    private val removed = mutableSetOf<String>()
    private val galleryUris = mutableMapOf<String, String>()

    /** Gallery entry if the clip was already downloaded in this session (avoids duplicates when sharing). */
    fun galleryUriOf(clip: ServerClip): String? = galleryUris[key(clip)]

    fun rememberGalleryUri(channel: String, name: String, uri: String) {
        galleryUris["$channel/$name"] = uri
    }

    private fun key(clip: ServerClip) = "${clip.channel}/${clip.name}"

    /** Reloads the list: when opening the tab (new clips from the player), on pull-to-refresh, and after trimming. */
    fun refresh() {
        loadJob?.cancel()
        _state.update { it.refreshStarted() }
        loadJob = viewModelScope.launch {
            val result = client.serverClips()
            _state.update { current ->
                when (result) {
                    is ApiResult.Ok -> current.copy(
                        clips = result.value.clips.filterNot { key(it) in removed },
                        canDelete = result.value.canDelete,
                        refreshing = false,
                        error = null,
                    )
                    ApiResult.LoggedOut -> current.copy(refreshing = false, loggedOut = true)
                    else -> current.copy(refreshing = false, error = loadError(result))
                }
            }
        }
    }

    fun delete(clip: ServerClip) {
        // Double tap guard: only one delete request per clip.
        if (!removed.add(key(clip))) return
        val started = session
        viewModelScope.launch {
            val result = client.deleteClip(clip.channel, clip.name)
            if (started != session) return@launch
            if (result != ClipDeleteResult.Deleted) removed.remove(key(clip))
            _state.update { current ->
                when (result) {
                    ClipDeleteResult.Deleted -> current.copy(
                        clips = current.clips?.filterNot { key(it) == key(clip) },
                        notice = "Clip deleted",
                    )
                    ClipDeleteResult.NotDeleted -> current.copy(notice = "Could not delete clip")
                    ClipDeleteResult.LoggedOut -> current.copy(loggedOut = true)
                    ClipDeleteResult.Forbidden -> current.copy(notice = "Only admins can delete clips")
                    is ClipDeleteResult.Failed -> current.copy(notice = result.message)
                }
            }
        }
    }

    fun noticeShown() = _state.update { it.copy(notice = null) }

    fun loggedOutHandled() = _state.update { ClipsUiState() }

    /** Signed out: keep nothing of the previous account. */
    fun reset() {
        session++
        loadJob?.cancel()
        removed.clear()
        galleryUris.clear()
        _state.value = ClipsUiState()
    }

    companion object {
        /** Error text when loading the clip list fails. */
        fun loadError(result: ApiResult<*>): String = when (result) {
            is ApiResult.Ok -> ""
            ApiResult.LoggedOut -> "Not signed in."
            ApiResult.TermsRequired -> "Please accept the terms of service once in your browser on the /terms page of your server."
            ApiResult.Forbidden -> "Your account is not allowed to view clips."
            ApiResult.NotFound -> "The server does not support the clip list yet (update required)."
            ApiResult.RateLimited -> "Too many requests. Please wait a moment."
            is ApiResult.ServerError -> "Server error (${result.code})."
            is ApiResult.NetworkError -> result.message
        }
    }
}
