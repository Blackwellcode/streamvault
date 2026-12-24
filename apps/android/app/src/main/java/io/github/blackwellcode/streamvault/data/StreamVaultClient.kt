package io.github.blackwellcode.streamvault.data

import android.util.Log
import io.github.blackwellcode.streamvault.player.ClipApi
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.math.BigDecimal
import java.util.concurrent.TimeUnit

/**
 * Access to StreamVault via the existing web sign-in (form + session cookie).
 * Redirects are never followed automatically, so that a jump to /login is recognized as "signed out"
 * instead of as an HTML response.
 */
class StreamVaultClient(
    baseUrl: HttpUrl,
    val cookieJar: SessionCookieJar,
    httpClient: OkHttpClient? = null,
    private val logError: (String, Throwable?) -> Unit = { msg, e -> Log.e(TAG, msg, e) },
) : ClipApi, TwitchApi, ChannelServer {
    /** Address of the server, always ending in `/`. */
    @Volatile var baseUrl: HttpUrl = baseUrl
        private set

    /** Points the client at another server; its session and CSRF token do not carry over. */
    fun useServer(url: HttpUrl) {
        if (url == baseUrl) return
        cookieJar.useServer(url)
        csrfToken = null
        baseUrl = url
    }

    /** Client for images (Coil): same cookie jar, redirects allowed. */
    val http: OkHttpClient = (httpClient ?: OkHttpClient()).newBuilder()
        .cookieJar(cookieJar)
        .addInterceptor { chain ->
            val stamp = SessionStamp(cookieJar.stamp())
            chain.proceed(chain.request().newBuilder().tag(SessionStamp::class.java, stamp).build())
        }
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val api: OkHttpClient = http.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    /** Slot calls hold [slotLock]: short upper limit, so that a hanging one does not hold up the next VOD. */
    private val slotApi: OkHttpClient = api.newBuilder().callTimeout(10, TimeUnit.SECONDS).build()

    /** Client for video data: same cookie, no redirects (302 to /login = signed out). */
    val media: OkHttpClient get() = api

    /** Marks a request with the session it was sent in. */
    private class SessionStamp(val value: Long)

    /** The server answered "signed out": drop the session, but only the one this request belonged to. */
    private fun dropSession(resp: Response) {
        resp.request.tag(SessionStamp::class.java)?.let { cookieJar.clearIfStill(it.value) }
    }

    fun hasStoredSession(): Boolean = cookieJar.hasSession()

    /** CSRF token of the current session (from `<meta name="csrf-token">`), for POST calls. */
    @Volatile private var csrfToken: String? = null

    /** Keeps login and logout separate, so that a later logout does not delete a freshly issued cookie. */
    private val sessionMutex = Mutex()

    /** Queues playback position uploads (fair, FIFO), so that an older position does not overtake a newer one. */
    private val progressMutex = Mutex()

    /** The server does not know `POST /api/app/progress` yet (404): do not send again until this point in time. */
    @Volatile private var progressUnsupportedUntilMs = 0L

    /**
     * Fetches the token from the home page. null = not signed in (redirect to /login,
     * cookie is then cleared). A page without a token and other errors throw [IOException].
     */
    private fun fetchCsrf(keepSession: Boolean = false): String? =
        api.newCall(
            get(url("/"), json = false).newBuilder().header("User-Agent", TOKEN_PAGE_USER_AGENT).build(),
        ).execute().use { resp ->
            when {
                resp.isSuccessful -> Parsing.metaCsrf(resp.body.string())
                    ?: throw IOException("Home page without CSRF token")
                resp.isRedirect -> {
                    val p = Parsing.redirectPath(resp.request.url, resp.header("Location")).orEmpty()
                    if (p.startsWith("/login")) {
                        if (!keepSession) dropSession(resp)
                        null
                    } else {
                        throw IOException("Home page redirects to $p")
                    }
                }
                else -> throw IOException("Home page HTTP ${resp.code}")
            }
        }.also { csrfToken = it }

    private fun url(path: String): HttpUrl = baseUrl.resolve(path) ?: error("invalid path $path")

    private fun get(url: HttpUrl, json: Boolean = true): Request = Request.Builder()
        .url(url)
        .header("Accept", if (json) "application/json" else "text/html")
        .header("User-Agent", USER_AGENT)
        .build()

    suspend fun login(username: String, password: String): LoginResult = withContext(Dispatchers.IO) {
        sessionMutex.withLock { loginLocked(username, password) }
    }

    private fun loginLocked(username: String, password: String): LoginResult {
        // Discard the old cookie so only a newly issued session cookie counts as success.
        cookieJar.clear()
        csrfToken = null
        return try {
            val loginUrl = url("/login")
            val csrf = api.newCall(get(loginUrl, json = false)).execute().use { resp ->
                when {
                    resp.isRedirect -> return classifyLoginRedirect(resp)
                    resp.code == 429 -> return LoginResult.RateLimited
                    !resp.isSuccessful -> return LoginResult.Failed("HTTP ${resp.code}")
                }
                val html = resp.body.string()
                Parsing.loginCsrf(html) ?: return LoginResult.Failed("Sign-in form without CSRF token")
            }
            val form = FormBody.Builder()
                .add("csrf_token", csrf)
                .add("username", username)
                .add("password", password)
                .build()
            val post = Request.Builder()
                .url(loginUrl)
                .header("User-Agent", USER_AGENT)
                .header("Referer", loginUrl.toString())
                .post(form)
                .build()
            api.newCall(post).execute().use { resp ->
                when {
                    resp.isRedirect -> classifyLoginRedirect(resp)
                    resp.code == 429 -> LoginResult.RateLimited
                    resp.code == 200 -> {
                        val html = resp.body.string()
                        // The server shows the sign-in form again; its error text is localized.
                        if (Parsing.loginCsrf(html) != null) LoginResult.WrongCredentials else LoginResult.Failed("unexpected response")
                    }
                    else -> LoginResult.Failed("HTTP ${resp.code}")
                }
            }
        } catch (e: IOException) {
            logError("Login: network error", e)
            LoginResult.Failed("No connection to the server")
        }
    }

    private fun classifyLoginRedirect(resp: Response): LoginResult {
        val path = Parsing.redirectPath(resp.request.url, resp.header("Location")).orEmpty()
        return when {
            path.startsWith("/login") -> LoginResult.Failed("Session expired, please try again")
            path.startsWith("/terms") -> LoginResult.TermsRequired
            cookieJar.hasSession() -> LoginResult.Success
            else -> LoginResult.Failed("no session cookie received")
        }
    }

    /** Releases the viewer slot, signs out on the server (best effort), and always clears the local cookie. */
    suspend fun logout() = withContext(Dispatchers.IO) {
        sessionMutex.withLock { logoutLocked() }
    }

    private suspend fun logoutLocked() {
        releaseSlot()
        try {
            val token = csrfToken ?: fetchCsrf()
            if (token != null) {
                val req = Request.Builder()
                    .url(url("/logout"))
                    .header("User-Agent", USER_AGENT)
                    .header("X-CSRFToken", token)
                    .post(FormBody.Builder().add("csrf_token", token).build())
                    .build()
                api.newCall(req).execute().close()
            }
        } catch (e: IOException) {
            logError("Server sign-out failed, clearing cookie locally", e)
        } finally {
            csrfToken = null
            cookieJar.clear()
        }
    }

    suspend fun recentVods(page: Int): ApiResult<VodPage> =
        getJson(url("/api/dashboard/recent_vods").newBuilder().addQueryParameter("page", page.toString()).build()) {
            Parsing.recentVods(baseUrl, it)
        }

    suspend fun channels(): ApiResult<ChannelList> =
        getJson(url("/api/app/channels")) { Parsing.channels(baseUrl, it) }

    /**
     * Channel list for background live alerts. If the server reports “signed out”, the cookie is kept:
     * a single glitch should not sign anyone out while the app is closed. The app resolves this on open.
     */
    suspend fun channelsKeepingSession(): ApiResult<ChannelList> =
        getJson(url("/api/app/channels"), keepSession = true) { Parsing.channels(baseUrl, it) }

    /** Watchlist for live alerts; like [channelsKeepingSession], without signing out. */
    suspend fun pinsKeepingSession(): ApiResult<List<TwitchChannel>> =
        getJson(twitchUrl("pins"), keepSession = true, app = true) { TwitchParsing.pins(baseUrl, it) }

    /** Per-channel alert toggles from the account; NotFound on a server without this endpoint. */
    suspend fun alertsKeepingSession(): ApiResult<AccountAlerts> =
        getJson(twitchUrl("alerts"), keepSession = true, app = true, parse = TwitchParsing::alerts)

    /** Also runs in the background and therefore never signs out. */
    suspend fun setAlert(login: String, on: Boolean): TwitchResult<Unit> {
        require(TwitchParsing.isLogin(login)) { "invalid login" }
        return twitchWrite("PUT", twitchUrl("alerts/$login", "on" to if (on) "1" else "0"), keepSession = true)
    }

    /** Profile picture of a Twitch channel via search; null if the server does not return one. */
    suspend fun avatarKeepingSession(login: String): ApiResult<String?> =
        getJson(twitchUrl("search", "q" to login), keepSession = true, app = true) { body ->
            TwitchParsing.search(baseUrl, body).channels.firstOrNull { it.login == login }?.avatarUrl
        }

    /** Live watch time per channel and positions per recording; the server tracks these itself. */
    suspend fun liveWatch(): ApiResult<LiveWatchHistory> =
        getJson(url("/api/app/live-watch"), keepSession = true) { LiveWatchHistory.parse(it) }

    /** Account clips (`GET /api/app/clips`). */
    suspend fun serverClips(limit: Int = 100): ApiResult<ServerClipList> =
        getJson(url("/api/app/clips").newBuilder().addQueryParameter("limit", limit.toString()).build()) {
            ClipParsing.serverClips(baseUrl, it)
        }

    /** Deletes a server clip; retries once if the CSRF token is stale. */
    suspend fun deleteClip(channel: String, filename: String): ClipDeleteResult =
        clipLock.withLock {
            withContext(Dispatchers.IO) {
                val u = pathUrl("clip", "delete", channel, filename)
                try {
                    repeat(2) {
                        val token = csrfToken ?: fetchCsrf() ?: return@withContext ClipDeleteResult.LoggedOut
                        val req = Request.Builder()
                            .url(u)
                            .header("User-Agent", USER_AGENT)
                            .header("Accept", "application/json")
                            .header("X-CSRFToken", token)
                            .header("X-Requested-With", "XMLHttpRequest")
                            .post(FormBody.Builder().add("csrf_token", token).build())
                            .build()
                        val result = api.newCall(req).executeCancellable { resp ->
                            when {
                                resp.isRedirect -> {
                                    val path = Parsing.redirectPath(resp.request.url, resp.header("Location")).orEmpty()
                                    if (path.startsWith("/login")) {
                                        dropSession(resp)
                                        ClipDeleteResult.LoggedOut
                                    } else ClipDeleteResult.Forbidden
                                }
                                resp.code == 401 -> {
                                    dropSession(resp)
                                    ClipDeleteResult.LoggedOut
                                }
                                resp.code == 403 -> null
                                resp.code == 200 -> try {
                                    if (JSONObject(resp.body.string()).optBoolean("success")) {
                                        ClipDeleteResult.Deleted
                                    } else ClipDeleteResult.NotDeleted
                                } catch (e: JSONException) {
                                    logError("POST ${u.encodedPath}: response is not valid JSON", e)
                                    ClipDeleteResult.Failed("Invalid response from the server")
                                }
                                else -> ClipDeleteResult.Failed("Delete failed (HTTP ${resp.code})")
                            }
                        }
                        if (result != null) return@withContext result
                        csrfToken = null
                    }
                    ClipDeleteResult.Forbidden
                } catch (e: IOException) {
                    coroutineContext.ensureActive()
                    logError("POST ${u.encodedPath}: network error", e)
                    ClipDeleteResult.Failed("No connection to the server")
                }
            }
        }

    suspend fun channelVods(channel: String, page: Int, newestFirst: Boolean = true): ApiResult<VodPage> {
        val u = baseUrl.newBuilder()
            .encodedPath("/")
            .addPathSegments("api/app/channels")
            .addPathSegment(channel)
            .addPathSegment("vods")
            .addQueryParameter("page", page.toString())
            .addQueryParameter("sort", if (newestFirst) "new" else "old")
            .build()
        return getJson(u) { Parsing.channelVods(baseUrl, it) }
    }

    /**
     * Account playback position (`GET /api/app/progress`); returns all entries when no parameter is given.
     * [timeoutMs] caps the entire request (connect, wait, read); null = client defaults.
     * Here, 404 means the server endpoint is not available yet and the app continues locally.
     */
    suspend fun progress(
        channel: String? = null,
        filename: String? = null,
        timeoutMs: Long? = null,
    ): ProgressResult = withContext(Dispatchers.IO) {
        val u = baseUrl.newBuilder().encodedPath("/api/app/progress")
        if (channel != null) u.addQueryParameter("channel", channel)
        if (filename != null) u.addQueryParameter("filename", filename)
        val callClient =
            if (timeoutMs == null) api else api.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
        try {
            callClient.newCall(get(u.build())).execute().use { resp ->
                when {
                    resp.isRedirect -> {
                        val path = Parsing.redirectPath(resp.request.url, resp.header("Location")).orEmpty()
                        if (path.startsWith("/login")) {
                            dropSession(resp)
                            ProgressResult.LoggedOut
                        } else {
                            ProgressResult.Failed("Redirect to $path")
                        }
                    }
                    resp.isSuccessful -> ProgressResult.Ok(Parsing.progressItems(resp.body.string()))
                    resp.code == 401 -> {
                        dropSession(resp)
                        ProgressResult.LoggedOut
                    }
                    resp.code == 404 -> ProgressResult.NotSupported
                    else -> ProgressResult.Failed("HTTP ${resp.code}")
                }
            }
        } catch (e: IOException) {
            logError("GET /api/app/progress: network error", e)
            ProgressResult.Failed("No connection to the server")
        } catch (e: JSONException) {
            logError("GET /api/app/progress: response is not valid JSON", e)
            ProgressResult.Failed("Invalid response from the server")
        }
    }

    /**
     * Reports a playback position (`POST /api/app/progress`, JSON + CSRF). On 403, like with the
     * slot calls, a fresh token is fetched once. Result: the server's `updated_ts` (seconds,
     * 0 if the response has none) or null = not saved (network, 4xx, 404).
     * Uploads run sequentially; after a 404, sending pauses for [PROGRESS_UNSUPPORTED_PAUSE_MS].
     */
    suspend fun saveProgress(
        channel: String,
        filename: String,
        positionSec: Double,
        durationSec: Double,
        done: Boolean,
    ): Long? = withContext(Dispatchers.IO) {
        if (System.currentTimeMillis() < progressUnsupportedUntilMs) return@withContext null
        progressMutex.withLock { postProgress(channel, filename, positionSec, durationSec, done) }
    }

    private fun postProgress(
        channel: String,
        filename: String,
        positionSec: Double,
        durationSec: Double,
        done: Boolean,
    ): Long? {
        val body = try {
            JSONObject()
                .put("channel", channel)
                .put("filename", filename)
                .put("position_sec", positionSec)
                .put("duration_sec", durationSec)
                .put("done", done)
                .toString()
        } catch (e: JSONException) {
            logError("POST /api/app/progress: values cannot be serialized as JSON", e)
            return null
        }
        return try {
            // Two attempts: 403 usually means "CSRF token stale", so fetch a fresh one once.
            repeat(2) {
                val token = csrfToken ?: fetchCsrf() ?: return null
                val req = Request.Builder()
                    .url(url(PROGRESS_PATH))
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "application/json")
                    .header("Content-Type", "application/json; charset=utf-8")
                    .header("X-CSRFToken", token)
                    .header("X-Requested-With", "XMLHttpRequest")
                    .post(body.toRequestBody(JSON_MEDIA_TYPE))
                    .build()
                var retry = false
                val saved = api.newCall(req).execute().use { resp ->
                    when {
                        resp.isRedirect -> {
                            val path = Parsing.redirectPath(resp.request.url, resp.header("Location")).orEmpty()
                            if (path.startsWith("/login")) dropSession(resp)
                            logError("POST /api/app/progress: redirect to $path", null)
                            null
                        }
                        resp.code == 403 -> {
                            retry = true
                            null
                        }
                        resp.code == 401 -> {
                            dropSession(resp)
                            null
                        }
                        resp.code == 404 -> {
                            // Endpoint not available on the server yet: continue locally only for a while.
                            progressUnsupportedUntilMs = System.currentTimeMillis() + PROGRESS_UNSUPPORTED_PAUSE_MS
                            null
                        }
                        resp.isSuccessful -> try {
                            Parsing.progressSaved(resp.body.string())
                        } catch (e: JSONException) {
                            // The position is saved; without a server timestamp, the app keeps its device time.
                            logError("POST /api/app/progress: response is not valid JSON", e)
                            0L
                        }
                        else -> {
                            logError("POST /api/app/progress: HTTP ${resp.code}", null)
                            null
                        }
                    }
                }
                if (!retry) return saved
                csrfToken = null
            }
            logError("POST /api/app/progress: CSRF rejected twice", null)
            null
        } catch (e: IOException) {
            logError("POST /api/app/progress: network error", e)
            null
        }
    }

    /** Chat overview for a VOD; [Vod.chatUrl] is the absolute chat URL. */
    suspend fun chatMeta(chatUrl: String): ApiResult<ChatMeta> {
        val u = chatUrl.toHttpUrlOrNull() ?: return ApiResult.NotFound
        return getJson(u.newBuilder().addQueryParameter("meta", "1").build()) { ChatParsing.meta(it) }
    }

    /** A 10-minute chunk of the chat. */
    suspend fun chatChunk(chatUrl: String, index: Int): ApiResult<List<ChatMessage>> {
        val u = chatUrl.toHttpUrlOrNull() ?: return ApiResult.NotFound
        return getJson(u.newBuilder().addQueryParameter("chunk", index.toString()).build()) { ChatParsing.chunk(it) }
    }

    /** Channel and global badge images; channel images override matching keys. */
    suspend fun chatBadges(channel: String): ApiResult<ChatBadges> {
        val global = getJson(badgeUrl("_global")) { ChatBadges.parse(baseUrl, it) }
        if (global is ApiResult.LoggedOut) return global
        val own = getJson(badgeUrl(channel)) { ChatBadges.parse(baseUrl, it) }
        if (own is ApiResult.LoggedOut) return own
        return when {
            global is ApiResult.Ok && own is ApiResult.Ok -> ApiResult.Ok(global.value + own.value)
            own is ApiResult.Ok -> own
            global is ApiResult.Ok -> global
            else -> own
        }
    }

    private fun badgeUrl(channel: String): HttpUrl = baseUrl.newBuilder()
        .encodedPath("/")
        .addPathSegments("chat/badges")
        .addPathSegment(channel)
        .build()

    /** Checks a channel's HLS transcoder status (`GET /api/live/ready/<channel>?t=<ms>`). */
    suspend fun liveReady(channel: String): LiveResult<LiveStatus> {
        val u = baseUrl.newBuilder()
            .encodedPath("/")
            .addPathSegments("api/live/ready")
            .addPathSegment(channel)
            .addQueryParameter("t", System.currentTimeMillis().toString())
            .build()
        return getLiveJson(u, refusals = true) { parseLiveReady(baseUrl.toString(), it) }
    }

    /** HLS playlist URL (`<base>/live/<channel>/stream.m3u8`) with an encoded channel segment. */
    fun livePlaylistUrl(channel: String): String = baseUrl.newBuilder()
        .encodedPath("/")
        .addPathSegment("live")
        .addPathSegment(channel)
        .addPathSegment("stream.m3u8")
        .build()
        .toString()

    /** Live chat messages since [since] Unix seconds (`GET /chat/live/<channel>?since=<since>`). */
    suspend fun liveChat(channel: String, since: Double): LiveResult<List<LiveChatLine>> {
        val sinceParam = if (since.isFinite() && since >= 0.0) {
            BigDecimal.valueOf(since).toPlainString()
        } else {
            "0.0"
        }
        val u = baseUrl.newBuilder()
            .encodedPath("/")
            .addPathSegments("chat/live")
            .addPathSegment(channel)
            .addQueryParameter("since", sinceParam)
            .build()
        return getLiveJson(u) { parseLiveChat(it) }
    }

    /** [refusals]: distinguish rejections with a specific error code immediately instead of continuing to wait. */
    private suspend fun <T> getLiveJson(u: HttpUrl, refusals: Boolean = false, parse: (String) -> T): LiveResult<T> =
        withContext(Dispatchers.IO) {
            try {
                api.newCall(appRequest(get(u))).executeCancellable { resp ->
                    when {
                        resp.isRedirect -> {
                            val path = Parsing.redirectPath(resp.request.url, resp.header("Location")).orEmpty()
                            if (path.startsWith("/login")) {
                                dropSession(resp)
                                LiveResult.LoggedOut
                            } else {
                                LiveResult.Failed("Redirect to $path")
                            }
                        }
                        resp.code == 200 -> LiveResult.Ok(parse(resp.body.string()))
                        resp.code == 401 -> {
                            dropSession(resp)
                            LiveResult.LoggedOut
                        }
                        resp.code == 404 -> LiveResult.NotFound
                        refusals && (resp.code == 403 || resp.code == 429) ->
                            when (TwitchParsing.errorCode(resp.body.string())) {
                                "forbidden" -> LiveResult.Forbidden
                                "too_many_live" -> LiveResult.TooManyLive
                                else -> LiveResult.Failed("HTTP ${resp.code}")
                            }
                        else -> LiveResult.Failed("HTTP ${resp.code}")
                    }
                }
            } catch (e: IOException) {
                coroutineContext.ensureActive()
                logError("GET ${u.encodedPath}: network error", e)
                LiveResult.Failed("No connection to the server")
            } catch (e: JSONException) {
                logError("GET ${u.encodedPath}: response is not valid JSON", e)
                LiveResult.Failed("Invalid response from the server")
            }
        }

    // ---- Twitch browser ----------------------------------------------------------------------

    /** With this header, admin routes respond with JSON instead of redirecting. */
    private fun appRequest(req: Request): Request = req.newBuilder().header("X-StreamVault-App", "1").build()

    private fun twitchUrl(path: String, vararg query: Pair<String, String?>): HttpUrl = url("/api/app/twitch/$path").newBuilder()
        .apply { query.forEach { (k, v) -> if (!v.isNullOrEmpty()) addQueryParameter(k, v) } }
        .build()

    override suspend fun twitchStreams(gameId: String?, language: String?, after: String?): TwitchResult<TwitchPage<TwitchStream>> =
        twitchGet(twitchUrl("streams", "game_id" to gameId, "language" to language, "after" to after), TwitchParsing::streams)

    override suspend fun twitchCategories(query: String?, after: String?): TwitchResult<TwitchPage<TwitchCategory>> =
        twitchGet(twitchUrl("categories", "q" to query, "after" to after), TwitchParsing::categories)

    override suspend fun twitchSearch(query: String): TwitchResult<TwitchSearch> =
        twitchGet(twitchUrl("search", "q" to query)) { TwitchParsing.search(baseUrl, it) }

    override suspend fun twitchPins(): TwitchResult<List<TwitchChannel>> =
        twitchGet(twitchUrl("pins")) { TwitchParsing.pins(baseUrl, it) }

    override suspend fun setTwitchPin(login: String, pinned: Boolean): TwitchResult<Unit> {
        require(TwitchParsing.isLogin(login)) { "invalid login" }
        return twitchWrite(if (pinned) "PUT" else "DELETE", twitchUrl("pins/$login"))
    }

    private suspend fun <T> twitchGet(u: HttpUrl, parse: (String) -> T): TwitchResult<T> = twitchCall(u) {
        api.newCall(appRequest(get(u))).executeCancellable { twitchResponse(it, parse = parse) }
    }

    /** Mutating call with CSRF token; fetches a fresh token once if it has expired. */
    private suspend fun twitchWrite(method: String, u: HttpUrl, keepSession: Boolean = false): TwitchResult<Unit> = twitchCall(u) {
        repeat(2) { attempt ->
            val token = csrfToken ?: fetchCsrf(keepSession) ?: return@twitchCall TwitchResult.Failed(TwitchError.LoggedOut)
            val req = appRequest(get(u)).newBuilder()
                .header("X-CSRFToken", token)
                .header("X-Requested-With", "XMLHttpRequest")
                .method(method, ByteArray(0).toRequestBody(null))
                .build()
            val result = api.newCall(req).executeCancellable { resp ->
                // “forbidden” is the role, any other 403 is an expired token.
                val body = if (resp.code == 403) resp.body.string() else null
                when {
                    body == null -> twitchResponse(resp, keepSession) { }
                    TwitchParsing.errorCode(body) == "forbidden" || attempt > 0 -> TwitchResult.Failed(TwitchError.Forbidden)
                    else -> null
                }
            }
            if (result != null) return@twitchCall result
            csrfToken = null
        }
        TwitchResult.Failed(TwitchError.Forbidden)
    }

    private suspend fun <T> twitchCall(u: HttpUrl, block: suspend () -> TwitchResult<T>): TwitchResult<T> =
        withContext(Dispatchers.IO) {
            try {
                block()
            } catch (e: IOException) {
                coroutineContext.ensureActive()
                logError("${u.encodedPath}: network error", e)
                TwitchResult.Failed(TwitchError.Network)
            } catch (e: JSONException) {
                logError("${u.encodedPath}: response is not valid JSON", e)
                TwitchResult.Failed(TwitchError.Unavailable)
            }
        }

    private fun <T> twitchResponse(resp: Response, keepSession: Boolean = false, parse: (String) -> T): TwitchResult<T> {
        if (resp.isRedirect) {
            val path = Parsing.redirectPath(resp.request.url, resp.header("Location")).orEmpty()
            return TwitchResult.Failed(
                when {
                    path.startsWith("/login") -> TwitchError.LoggedOut.also { if (!keepSession) dropSession(resp) }
                    path.startsWith("/terms") -> TwitchError.TermsRequired
                    else -> TwitchError.Unavailable
                },
            )
        }
        val body = resp.body.string()
        if (resp.code == 200) return TwitchResult.Ok(parse(body))
        val code = TwitchParsing.errorCode(body)
        logError("${resp.request.url.encodedPath}: HTTP ${resp.code} (${code ?: "-"})", null)
        return TwitchResult.Failed(
            when {
                resp.code == 401 -> TwitchError.LoggedOut.also { if (!keepSession) dropSession(resp) }
                resp.code == 400 && Parsing.isTermsError(body) -> TwitchError.TermsRequired
                code == "too_many_pins" -> TwitchError.TooManyPins
                code == "twitch_not_configured" -> TwitchError.NotConfigured
                resp.code == 403 -> TwitchError.Forbidden
                resp.code == 404 -> TwitchError.NotFound
                resp.code == 429 -> TwitchError.RateLimited
                else -> TwitchError.Unavailable
            },
        )
    }

    // ---- Recording (Admin) --------------------------------------------------

    override suspend fun sources(): ServerResult<Map<String, SourceFlags>> =
        adminCall("/api/app/admin/overview") {
            api.newCall(appRequest(get(url("/api/app/admin/overview")))).executeCancellable { resp ->
                val body = resp.body.string()
                if (resp.code != 200) adminFailure(resp, body)
                else ChannelServerParsing.sources(body)?.let { ServerResult.Ok(it) } ?: ServerResult.Failed("Could not fetch channel list")
            }
        }

    override suspend fun addSource(login: String, record: Boolean): ServerResult<Unit> =
        adminPost("add", null, mapOf("channel" to login, "archive_name" to "", "mode" to if (record) "record" else "live_only"))

    override suspend fun setRecord(login: String, on: Boolean): ServerResult<Unit> =
        adminPost("source_record", login, mapOf("enabled" to if (on) "1" else "0"))

    /** Form POST to `/channels/<action>[/<login>]`; retries exactly once if the CSRF token has expired. */
    private suspend fun adminPost(action: String, login: String?, fields: Map<String, String>): ServerResult<Unit> {
        val name = login ?: fields.getValue("channel")
        require(TwitchParsing.isLogin(name)) { "invalid login" }
        val u = url("/channels/$action" + if (login != null) "/$login" else "")
        return adminCall(u.encodedPath) {
            repeat(2) {
                val token = csrfToken ?: fetchCsrf() ?: return@adminCall ServerResult.LoggedOut
                val form = FormBody.Builder().add("csrf_token", token)
                fields.forEach { (k, v) -> form.add(k, v) }
                val req = appRequest(get(u)).newBuilder().header("X-CSRFToken", token).post(form.build()).build()
                val result = api.newCall(req).executeCancellable { resp ->
                    val body = resp.body.string()
                    when {
                        resp.isSuccessful -> ChannelServerParsing.refusal(body)
                            ?.let { ServerResult.Failed(it.ifBlank { "The server rejected that." }) }
                            ?: ServerResult.Ok(Unit)
                        // “forbidden” is the role, any other 403 is an expired token.
                        resp.code == 403 && TwitchParsing.errorCode(body) != "forbidden" -> null
                        else -> adminFailure(resp, body)
                    }
                }
                if (result != null) return@adminCall result
                csrfToken = null
            }
            ServerResult.Failed("Access denied")
        }
    }

    private suspend fun <T> adminCall(path: String, block: suspend () -> ServerResult<T>): ServerResult<T> =
        withContext(Dispatchers.IO) {
            try {
                block()
            } catch (e: IOException) {
                coroutineContext.ensureActive()
                logError("$path: network error", e)
                ServerResult.Failed("No connection to the server")
            } catch (e: JSONException) {
                logError("$path: response is not valid JSON", e)
                ServerResult.Failed("Invalid response from the server")
            }
        }

    private fun adminFailure(resp: Response, body: String): ServerResult<Nothing> {
        val code = TwitchParsing.errorCode(body)
        logError("${resp.request.url.encodedPath}: HTTP ${resp.code} (${code ?: "-"})", null)
        return when {
            // Keep the cookie: the next regular request determines whether the session has really expired.
            resp.code == 401 -> ServerResult.LoggedOut
            resp.code == 403 -> ServerResult.Forbidden
            // Without app mode the server redirects; unknown routes respond with 404 without a custom error code.
            resp.isRedirect -> ServerResult.NotSupported
            resp.code == 404 && (code == null || code.startsWith("http_")) -> ServerResult.NotSupported
            resp.code == 429 -> ServerResult.Failed("Too many requests, please wait a moment")
            else -> ServerResult.Failed(
                ChannelServerParsing.refusal(body)?.ifBlank { null } ?: "Server error (HTTP ${resp.code})",
            )
        }
    }

    // ---- Clips -------------------------------------------------------------------------------

    /**
     * Starts an instant clip on the server (`POST /clip/instant/<channel>`).
     * Without [vodFilename]: the last 30 s of the live stream, ending [behindSec] before the live edge.
     * With it: a snippet around [positionSec].
     */
    override suspend fun startClip(channel: String, vodFilename: String?, positionSec: Double?, behindSec: Double?): ClipResult {
        val fields = buildMap {
            put("source", if (vodFilename == null) "live" else "vod")
            if (vodFilename != null) put("filename", vodFilename)
            if (positionSec != null && positionSec.isFinite() && positionSec >= 0.0) {
                put("position", BigDecimal.valueOf(positionSec).setScale(2, java.math.RoundingMode.HALF_UP).toPlainString())
            }
            if (vodFilename == null && behindSec != null && behindSec.isFinite() && behindSec > 0.0) {
                put("behind", BigDecimal.valueOf(behindSec.coerceAtMost(MAX_CLIP_BEHIND_SEC)).setScale(2, java.math.RoundingMode.HALF_UP).toPlainString())
            }
        }
        return postClip(pathUrl("clip", "instant", channel), fields)
    }

    /** Trims a finished clip to [startSec]–[endSec]; the server creates a new clip. */
    override suspend fun trimClip(streamer: String, clipFilename: String, startSec: Double, endSec: Double): ClipResult {
        if (!startSec.isFinite() || !endSec.isFinite()) return ClipResult.Failed("Invalid range")
        val fmt = { v: Double -> BigDecimal.valueOf(v).setScale(2, java.math.RoundingMode.HALF_UP).toPlainString() }
        return postClip(
            pathUrl("clip", "trim", streamer, clipFilename),
            mapOf("start" to fmt(startSec), "end" to fmt(endSec)),
        )
    }

    /** Status of a clip job (`GET /clip/job/<id>`). */
    override suspend fun clipJob(jobId: String): ClipResult = withContext(Dispatchers.IO) {
        val u = pathUrl("clip", "job", jobId)
        try {
            api.newCall(get(u)).executeCancellable { resp -> clipResponse(resp) }
        } catch (e: IOException) {
            coroutineContext.ensureActive()
            logError("GET /clip/job: network error", e)
            ClipResult.Failed("No connection to the server")
        }
    }

    /**
     * Downloads the clip file ([mediaUrl], relative path from the server) into [sink].
     * Only URLs on the user's own server; throws [IOException] on error.
     */
    override suspend fun downloadClip(mediaUrl: String, sink: java.io.OutputStream): Long = withContext(Dispatchers.IO) {
        val u = clipMediaUrl(mediaUrl) ?: throw IOException("Invalid clip URL")
        api.newCall(get(u, json = false).newBuilder().header("Accept", "video/mp4").build())
            .executeCancellable { resp ->
                if (resp.code == 401 || (resp.isRedirect && resp.header("Location").orEmpty().contains("/login"))) {
                    throw IOException("Signed out, please sign in again")
                }
                if (resp.code != 200) throw IOException("Clip download HTTP ${resp.code}")
                resp.body.byteStream().use { input -> input.copyTo(sink) }
            }
    }

    /** Absolute URL for a relative clip path; null for a foreign host or scheme. */
    internal fun clipMediaUrl(mediaUrl: String): HttpUrl? {
        if (!mediaUrl.startsWith("/") || mediaUrl.startsWith("//")) return null
        val u = baseUrl.resolve(mediaUrl) ?: return null
        return u.takeIf { it.host == baseUrl.host && it.scheme == baseUrl.scheme && it.port == baseUrl.port }
    }

    private fun pathUrl(vararg segments: String): HttpUrl = baseUrl.newBuilder()
        .encodedPath("/")
        .apply { segments.forEach { addPathSegment(it) } }
        .build()

    private val clipLock = Mutex()

    private suspend fun postClip(u: HttpUrl, fields: Map<String, String>): ClipResult = clipLock.withLock {
        withContext(Dispatchers.IO) {
            try {
                // Two attempts: 403 usually means "CSRF token stale", so fetch a fresh one once.
                repeat(2) {
                    val token = csrfToken ?: fetchCsrf() ?: return@withContext ClipResult.LoggedOut
                    val form = FormBody.Builder().add("csrf_token", token)
                    fields.forEach { (k, v) -> form.add(k, v) }
                    val req = Request.Builder()
                        .url(u)
                        .header("User-Agent", USER_AGENT)
                        .header("Accept", "application/json")
                        .header("X-CSRFToken", token)
                        .header("X-Requested-With", "XMLHttpRequest")
                        .post(form.build())
                        .build()
                    val result = api.newCall(req).executeCancellable { resp ->
                        if (resp.code == 403) null else clipResponse(resp)
                    }
                    if (result != null) return@withContext result
                    csrfToken = null
                }
                ClipResult.Forbidden
            } catch (e: IOException) {
                coroutineContext.ensureActive()
                logError("POST ${u.encodedPath}: network error", e)
                ClipResult.Failed("No connection to the server")
            }
        }
    }

    private fun clipResponse(resp: Response): ClipResult {
        if (resp.isRedirect) {
            val p = Parsing.redirectPath(resp.request.url, resp.header("Location")).orEmpty()
            return if (p.startsWith("/login")) {
                dropSession(resp)
                ClipResult.LoggedOut
            } else {
                ClipResult.Forbidden
            }
        }
        if (resp.code == 401) {
            dropSession(resp)
            return ClipResult.LoggedOut
        }
        if (resp.code == 403) return ClipResult.Forbidden
        if (resp.code == 429) return ClipResult.Failed("Too many clips, please wait a moment")
        val body = resp.body.string()
        if (resp.code == 200) {
            return try {
                ClipResult.Ok(ClipParsing.job(body))
            } catch (e: JSONException) {
                logError("Clip: response is not valid JSON", e)
                ClipResult.Failed("Invalid response from the server")
            }
        }
        return ClipResult.Failed(ClipParsing.errorMessage(body) ?: "Clip failed (HTTP ${resp.code})")
    }

    /** Acquires a viewer slot for this VOD. */
    suspend fun claimSlot(channel: String, filename: String): SlotResult =
        postSlot("/api/vod/slot", mapOf("streamer" to channel, "filename" to filename))

    /** Keeps the slot alive; call every `heartbeatSec`. */
    suspend fun slotHeartbeat(): SlotResult = postSlot("/api/vod/slot/heartbeat", emptyMap())

    /** Releases the slot (best effort). */
    suspend fun releaseSlot() {
        postSlot("/api/vod/slot/release", emptyMap())
    }

    /**
     * Slot calls run sequentially: the server tracks one slot per user. A delayed
     * release must not clear a slot requested afterwards.
     */
    private val slotLock = Mutex()

    private suspend fun postSlot(path: String, fields: Map<String, String>): SlotResult =
        slotLock.withLock { postSlotLocked(path, fields) }

    private suspend fun postSlotLocked(path: String, fields: Map<String, String>): SlotResult =
        withContext(Dispatchers.IO) {
            try {
                // Two attempts: 403 usually means "CSRF token stale", so fetch a fresh one once.
                repeat(2) {
                    val token = csrfToken ?: fetchCsrf() ?: return@withContext SlotResult.LoggedOut
                    val form = FormBody.Builder().add("csrf_token", token)
                    fields.forEach { (k, v) -> form.add(k, v) }
                    val req = Request.Builder()
                        .url(url(path))
                        .header("User-Agent", USER_AGENT)
                        .header("Accept", "application/json")
                        .header("X-CSRFToken", token)
                        .header("X-Requested-With", "XMLHttpRequest")
                        .post(form.build())
                        .build()
                    val result = slotApi.newCall(req).execute().use { resp ->
                        when {
                            resp.isRedirect -> {
                                val p = Parsing.redirectPath(resp.request.url, resp.header("Location")).orEmpty()
                                if (p.startsWith("/login")) SlotResult.LoggedOut else SlotResult.Failed("Redirect to $p")
                            }
                            resp.code == 403 -> null
                            resp.code == 401 -> SlotResult.LoggedOut
                            else -> Parsing.slot(resp.code, resp.body.string(), resp.header("Retry-After"))
                        }.also { if (it is SlotResult.LoggedOut) dropSession(resp) }
                    }
                    if (result != null) {
                        return@withContext result
                    }
                    csrfToken = null
                }
                SlotResult.Failed("Access denied (403)")
            } catch (e: IOException) {
                logError("POST $path: network error", e)
                SlotResult.Failed("No connection to the server")
            }
        }

    private suspend fun <T> getJson(u: HttpUrl, keepSession: Boolean = false, app: Boolean = false, parse: (String) -> T): ApiResult<T> =
        withContext(Dispatchers.IO) {
            try {
                api.newCall(if (app) appRequest(get(u)) else get(u)).executeCancellable { resp ->
                    val result: ApiResult<T> = when {
                        resp.isRedirect -> {
                            val path = Parsing.redirectPath(resp.request.url, resp.header("Location")).orEmpty()
                            when {
                                path.startsWith("/terms") -> ApiResult.TermsRequired
                                path.startsWith("/login") -> ApiResult.LoggedOut
                                // External redirect: not proof of an expired session, keep the cookie.
                                else -> ApiResult.NetworkError("Unexpected redirect from the server")
                            }
                        }
                        resp.code == 200 -> ApiResult.Ok(parse(resp.body.string()))
                        resp.code == 401 -> ApiResult.LoggedOut
                        resp.code == 400 && Parsing.isTermsError(resp.body.string()) -> ApiResult.TermsRequired
                        resp.code == 403 -> ApiResult.Forbidden
                        resp.code == 404 -> ApiResult.NotFound
                        resp.code == 429 -> ApiResult.RateLimited
                        else -> ApiResult.ServerError(resp.code)
                    }
                    if (result is ApiResult.LoggedOut && !keepSession) dropSession(resp)
                    result
                }
            } catch (e: IOException) {
                coroutineContext.ensureActive()
                logError("GET ${u.encodedPath}: network error", e)
                ApiResult.NetworkError("No connection to the server")
            } catch (e: JSONException) {
                logError("GET ${u.encodedPath}: response is not valid JSON", e)
                ApiResult.ServerError(200)
            }
        }

    /**
     * Like `execute().use(block)`, but cancels the HTTP call as soon as the coroutine is cancelled
     * (otherwise a blocked call would keep running until timeout).
     */
    private suspend fun <R> Call.executeCancellable(block: (Response) -> R): R = coroutineScope {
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

    companion object {
        private const val TAG = "StreamVaultApi"

        /** Upper limit for the offset behind the live edge (server: MAX_LIVE_END_OFFSET_SEC). */
        private const val MAX_CLIP_BEHIND_SEC = 60.0
        private const val USER_AGENT = "StreamVaultAndroid"
        private const val PROGRESS_PATH = "/api/app/progress"
        private const val PROGRESS_UNSUPPORTED_PAUSE_MS = 10 * 60_000L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        /**
         * Only for fetching the CSRF token: if the User-Agent contains "android"/"mobile", the
         * server returns the mobile home page, which has no `<meta name="csrf-token">`.
         */
        private const val TOKEN_PAGE_USER_AGENT = "StreamVaultApp"
    }
}
