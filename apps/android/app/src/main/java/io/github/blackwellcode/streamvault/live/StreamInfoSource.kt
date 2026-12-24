package io.github.blackwellcode.streamvault.live

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.util.Log
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONException
import io.github.blackwellcode.streamvault.data.LiveResult
import java.io.IOException
import kotlin.coroutines.coroutineContext

/**
 * Fetches stream info via `GET /api/twitch/stream/<login>` with the session cookie.
 * [server] is asked on every call because the server can be changed at sign-in.
 * [http] must not follow redirects, so a jump to /login is recognized as signed out.
 * The session itself stays untouched: the live session reports a sign-out.
 */
class StreamInfoSource(
    private val server: () -> HttpUrl,
    private val http: OkHttpClient,
    private val logError: (String, Throwable) -> Unit = { msg, e -> Log.e(TAG, msg, e) },
) {
    constructor(
        baseUrl: HttpUrl,
        http: OkHttpClient,
        logError: (String, Throwable) -> Unit = { msg, e -> Log.e(TAG, msg, e) },
    ) : this({ baseUrl }, http, logError)

    suspend fun fetch(login: String): LiveResult<StreamInfo?> = withContext(Dispatchers.IO) {
        val url = server().newBuilder()
            .encodedPath("/")
            .addPathSegments("api/twitch/stream")
            .addPathSegment(login)
            .build()
        val request = Request.Builder().url(url)
            .header("Accept", "application/json")
            .header("User-Agent", USER_AGENT)
            // Makes the server answer with JSON instead of a redirect.
            .header("X-StreamVault-App", "1")
            .build()
        try {
            http.newCall(request).executeCancellable { resp -> resp.toLiveResult { StreamInfoParsing.parse(it) } }
        } catch (e: IOException) {
            coroutineContext.ensureActive()
            logError("Stream info: network error", e)
            LiveResult.Failed("No connection to the server")
        } catch (e: JSONException) {
            logError("Stream info: response is not valid JSON", e)
            LiveResult.Failed("Invalid response from the server")
        }
    }

    private companion object {
        const val TAG = "StreamVaultStreamInfo"
        const val USER_AGENT = "StreamVaultAndroid"
    }
}

/** Interprets the response of a session endpoint; [parse] reads the text of a 200. */
internal fun <T> Response.toLiveResult(parse: (String) -> T): LiveResult<T> = when {
    isRedirect -> {
        val location = header("Location").orEmpty()
        val path = request.url.resolve(location)?.encodedPath ?: location
        if (path.startsWith("/login")) LiveResult.LoggedOut else LiveResult.Failed("Redirect to $path")
    }
    code == 200 -> LiveResult.Ok(parse(body.string()))
    code == 401 -> LiveResult.LoggedOut
    code == 404 -> LiveResult.NotFound
    else -> LiveResult.Failed("HTTP $code")
}

/** Runs the call and cancels it as soon as the coroutine ends. */
internal suspend fun <R> Call.executeCancellable(block: (Response) -> R): R = coroutineScope {
    val call = this@executeCancellable
    val guard = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            call.cancel()
        }
    }
    try {
        call.execute().use(block)
    } finally {
        guard.cancel()
    }
}

/**
 * Polls the stream info of an open live channel regularly.
 * Errors keep the last state (start time stays valid); signing out ends polling,
 * the sign-out itself is reported by the live session. It pauses in the background ([setForeground]).
 */
class StreamInfoTracker(
    private val scope: CoroutineScope,
    private val fetch: suspend (String) -> LiveResult<StreamInfo?>,
    private val intervalMs: Long = 60_000L,
    private val retryMs: Long = 20_000L,
    private val logWarn: (String) -> Unit = { Log.w(TAG, it) },
) {
    private val _info = MutableStateFlow<StreamInfo?>(null)
    val info: StateFlow<StreamInfo?> = _info.asStateFlow()
    private val foreground = MutableStateFlow(true)
    private var job: Job? = null

    /** Nobody sees the info while hidden; back on screen, a fetch that became due meanwhile is made up for. */
    fun setForeground(visible: Boolean) {
        foreground.value = visible
    }

    fun start(login: String) {
        stop()
        job = scope.launch {
            var failures = 0
            while (isActive) {
                foreground.first { it }
                val result = fetch(login)
                if (result !is LiveResult.Failed) failures = 0
                val wait = when (result) {
                    is LiveResult.Ok -> { _info.value = result.value; intervalMs }
                    LiveResult.NotFound, LiveResult.Forbidden, LiveResult.TooManyLive -> { _info.value = null; intervalMs }
                    LiveResult.LoggedOut -> { _info.value = null; return@launch }
                    is LiveResult.Failed -> {
                        failures++
                        if (failures == 1) logWarn("Stream info unavailable: ${result.reason}")
                        // Server gone for longer: do not keep counting an outdated uptime.
                        if (failures >= MAX_FAILURES) _info.value = null
                        // Permanent error: do not ask more often than in normal operation.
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
