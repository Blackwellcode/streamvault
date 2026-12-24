package io.github.blackwellcode.streamvault

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import io.github.blackwellcode.streamvault.data.ChannelServer
import io.github.blackwellcode.streamvault.data.ServerResult
import io.github.blackwellcode.streamvault.data.SourceFlags

data class ChannelManagerState(
    /** Server state per Twitch login; null = not loaded yet, so nothing can be toggled. */
    val sources: Map<String, SourceFlags>? = null,
    val loading: Boolean = false,
    /** Last loading error; the previous state remains visible alongside it. */
    val error: String? = null,
    /** Channels whose toggle is currently being switched on the server. */
    val busy: Set<String> = emptySet(),
    /** Feedback from the last toggle. */
    val message: String? = null,
)

/**
 * Recording per channel on the server (admins only). Before each toggle, the server
 * state is fetched fresh: a missing channel is added, an existing one is simply toggled.
 */
class ChannelManager(
    private val api: ChannelServer,
    private val scope: CoroutineScope,
    private val logError: (String) -> Unit = { Log.e(TAG, it) },
) {
    private val _state = MutableStateFlow(ChannelManagerState())
    val state: StateFlow<ChannelManagerState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private val jobs = mutableMapOf<String, Job>()

    fun load() {
        if (loadJob?.isActive == true) return
        _state.update { it.copy(loading = true, error = null) }
        loadJob = scope.launch {
            val result = api.sources()
            _state.update { s ->
                when (result) {
                    // Anything currently being toggled reports through its own job.
                    is ServerResult.Ok -> s.copy(sources = result.value + s.sources.orEmpty().filterKeys { it in s.busy }, loading = false)
                    is ServerResult.Failed, ServerResult.LoggedOut, ServerResult.Forbidden, ServerResult.NotSupported ->
                        s.copy(loading = false, error = "Could not load recording status: ${reason(result)}")
                }
            }
        }
    }

    fun setRecord(login: String, name: String, on: Boolean) = switch(login, name, on) { known ->
        if (known) api.setRecord(login, on) else api.addSource(login, record = true)
    }

    fun messageShown() = _state.update { it.copy(message = null) }

    fun reset() {
        loadJob?.cancel()
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        _state.value = ChannelManagerState()
    }

    private fun switch(
        login: String,
        name: String,
        on: Boolean,
        write: suspend (known: Boolean) -> ServerResult<Unit>,
    ) {
        if (login in _state.value.busy) return
        _state.update { it.copy(busy = it.busy + login, message = null) }
        jobs[login] = scope.launch {
            val before = api.sources()
            val current = (before as? ServerResult.Ok)?.value?.get(login)
            val written = when {
                before !is ServerResult.Ok -> before
                (current?.record ?: false) == on -> ServerResult.Ok(Unit)
                else -> write(current != null)
            }
            // Always display what the server actually saved afterwards: even a failed request may have already
            // added the channel or simply lost its response.
            val after = if (before is ServerResult.Ok) api.sources() else before
            val stored = (after as? ServerResult.Ok)?.value?.get(login)
            val reached = after is ServerResult.Ok && (stored?.record ?: false) == on
            val message = when {
                written !is ServerResult.Ok && !reached -> "$name: Recording not toggled. ${reason(written)}"
                after !is ServerResult.Ok -> "$name: Recording toggled, could not fetch new state. ${reason(after)}"
                !reached -> "$name: The server did not apply the recording switch."
                on -> "$name is now being recorded."
                else -> "$name is no longer being recorded."
            }
            if (written !is ServerResult.Ok) logError("Recording for $login not toggled: $written")
            _state.update { s ->
                val rest = s.sources.orEmpty() - login
                val sources = when {
                    after !is ServerResult.Ok -> s.sources
                    stored == null -> rest
                    else -> rest + (login to stored)
                }
                s.copy(sources = sources, busy = s.busy - login, message = message)
            }
            jobs.remove(login)
        }
    }

    private fun reason(result: ServerResult<*>): String = when (result) {
        is ServerResult.Ok -> ""
        is ServerResult.Failed -> result.message
        ServerResult.LoggedOut -> "Please sign in again."
        ServerResult.Forbidden -> "Only admins can do that."
        ServerResult.NotSupported -> "The server does not support this feature yet."
    }

    private companion object {
        const val TAG = "ChannelManager"
    }
}
