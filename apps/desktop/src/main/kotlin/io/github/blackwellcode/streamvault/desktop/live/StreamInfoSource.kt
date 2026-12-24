package io.github.blackwellcode.streamvault.desktop.live

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import io.github.blackwellcode.streamvault.data.LiveResult
import io.github.blackwellcode.streamvault.data.executeCancellable
import io.github.blackwellcode.streamvault.data.toLiveResult
import io.github.blackwellcode.streamvault.platform.Log
import java.io.IOException
import kotlin.coroutines.coroutineContext

/**
 * Fetches stream info via `GET /api/twitch/stream/<login>` with the session cookie.
 * [http] must not follow redirects, so a jump to /login is recognized as signed out.
 */
class StreamInfoSource(private val server: () -> HttpUrl, private val http: OkHttpClient) {
    constructor(baseUrl: HttpUrl, http: OkHttpClient) : this({ baseUrl }, http)

    suspend fun fetch(login: String): LiveResult<StreamInfo?> = withContext(Dispatchers.IO) {
        val url = server().newBuilder()
            .encodedPath("/")
            .addPathSegments("api/twitch/stream")
            .addPathSegment(login)
            .build()
        val request = Request.Builder().url(url)
            .header("Accept", "application/json")
            .header("User-Agent", USER_AGENT)
            .build()
        try {
            http.newCall(request).executeCancellable { resp -> resp.toLiveResult { StreamInfoParsing.parse(it) } }
        } catch (e: IOException) {
            coroutineContext.ensureActive()
            Log.e(TAG, "Stream info: network error", e)
            LiveResult.Failed("No connection to the server")
        } catch (e: JSONException) {
            Log.e(TAG, "Stream info: response is not valid JSON", e)
            LiveResult.Failed("Invalid response from the server")
        }
    }

    private companion object {
        const val TAG = "StreamVaultStreamInfo"
        const val USER_AGENT = "StreamVaultDesktop"
    }
}

/**
 * Polls the stream info of an open live channel regularly.
 * Errors keep the last state (start time stays valid); signing out ends polling,
 * the sign-out itself ends the live session.
 */
class StreamInfoTracker(
    private val scope: CoroutineScope,
    private val fetch: suspend (String) -> LiveResult<StreamInfo?>,
    private val intervalMs: Long = 60_000L,
    private val retryMs: Long = 20_000L,
) {
    private val _info = MutableStateFlow<StreamInfo?>(null)
    val info: StateFlow<StreamInfo?> = _info.asStateFlow()
    private var job: Job? = null

    fun start(login: String) {
        stop()
        job = scope.launch {
            var failures = 0
            while (isActive) {
                val result = fetch(login)
                if (result !is LiveResult.Failed) failures = 0
                val wait = when (result) {
                    is LiveResult.Ok -> { _info.value = result.value; intervalMs }
                    LiveResult.NotFound, LiveResult.Forbidden, LiveResult.TooManyLive -> { _info.value = null; intervalMs }
                    LiveResult.LoggedOut -> { _info.value = null; return@launch }
                    is LiveResult.Failed -> {
                        failures++
                        if (failures == 1) Log.w(TAG, "Stream info could not be loaded: ${result.reason}")
                        // Server gone longer: don't keep counting a stale uptime.
                        if (failures >= MAX_FAILURES) _info.value = null
                        // Persistent error: don't poll faster than in normal operation.
                        if (failures > MAX_FAILURES) intervalMs else retryMs
                    }
                }
                delay(wait)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        _info.value = null
    }

    private companion object {
        const val TAG = "StreamVaultStreamInfo"
        const val MAX_FAILURES = 3
    }
}
