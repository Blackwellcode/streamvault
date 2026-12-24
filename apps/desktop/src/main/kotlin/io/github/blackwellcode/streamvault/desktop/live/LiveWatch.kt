package io.github.blackwellcode.streamvault.desktop.live

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import io.github.blackwellcode.streamvault.data.LiveResult
import io.github.blackwellcode.streamvault.data.LiveWatchHistory
import io.github.blackwellcode.streamvault.data.executeCancellable
import io.github.blackwellcode.streamvault.data.toLiveResult
import io.github.blackwellcode.streamvault.platform.Log
import java.io.IOException
import kotlin.coroutines.coroutineContext

private const val TAG = "StreamVaultLiveWatch"

/**
 * Fetches what this account has watched live via `GET /api/app/live-watch` with the session cookie.
 * [http] must not follow redirects, so a jump to /login is recognized as signed out.
 */
class LiveWatchSource(private val server: () -> HttpUrl, private val http: OkHttpClient) {
    suspend fun fetch(): LiveResult<LiveWatchHistory> = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(server().newBuilder().encodedPath("/api/app/live-watch").build())
            .header("Accept", "application/json")
            .header("User-Agent", "StreamVaultDesktop")
            .build()
        try {
            http.newCall(request).executeCancellable { resp -> resp.toLiveResult { LiveWatchHistory.parse(it) } }
        } catch (e: IOException) {
            coroutineContext.ensureActive()
            Log.e(TAG, "Live watch times: network error", e)
            LiveResult.Failed("No connection to the server")
        } catch (e: JSONException) {
            Log.e(TAG, "Live watch times: response is not valid", e)
            LiveResult.Failed("Invalid response from the server")
        }
    }
}

/** Last known live watch times; errors and servers without this endpoint keep the previous state. */
class LiveWatchModel(
    private val scope: CoroutineScope,
    private val fetch: suspend () -> LiveResult<LiveWatchHistory>,
) {
    private val _history = MutableStateFlow(LiveWatchHistory())
    val history: StateFlow<LiveWatchHistory> = _history.asStateFlow()
    private var job: Job? = null

    fun reload() {
        job?.cancel()
        job = scope.launch {
            when (val r = fetch()) {
                is LiveResult.Ok -> _history.value = r.value
                is LiveResult.Failed -> Log.w(TAG, "Live watch times could not be loaded: ${r.reason}")
                // Older server or signed out: other calls report the latter.
                else -> Unit
            }
        }
    }

    /** On sign-out: forget the times and drop a running answer. */
    fun clear() {
        job?.cancel()
        job = null
        _history.value = LiveWatchHistory()
    }
}
