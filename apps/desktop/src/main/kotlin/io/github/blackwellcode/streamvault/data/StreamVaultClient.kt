package io.github.blackwellcode.streamvault.data

import io.github.blackwellcode.streamvault.platform.Log
import io.github.blackwellcode.streamvault.player.ClipApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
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
) : ClipApi, TwitchApi {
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
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val api: OkHttpClient = http.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    /** Client for video data: same cookie, no redirects (302 to /login = signed out). */
    val media: OkHttpClient get() = api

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
    private fun fetchCsrf(): String? {
        val stamp = cookieJar.stamp()
        val token = api.newCall(
            get(url("/"), json = false).newBuilder().header("User-Agent", TOKEN_PAGE_USER_AGENT).build(),
        ).execute().use { resp ->
            when {
                resp.isSuccessful -> Parsing.metaCsrf(resp.body.string())
                    ?: throw IOException("Home page without CSRF token")
                resp.isRedirect -> {
                    val p = Parsing.redirectPath(resp.request.url, resp.header("Location")).orEmpty()
                    // The home page only requires sign-in; its redirect itself is the cross-check.
                    if (p.startsWith("/login")) {
                        cookieJar.clearIfStill(stamp)
                        if (cookieJar.hasSession()) throw IOException("Sign-in changed while the token was fetched")
                        null
                    } else {
                        throw IOException("Home page redirects to $p")
                    }
                }
                else -> throw IOException("Home page HTTP ${resp.code}")
            }
        }
        // A token of an older session must not be used for the next one.
        if (token == null || cookieJar.stamp() == stamp) csrfToken = token
        return token
    }

    /**
     * A 401 or a redirect to /login from a single endpoint does not yet prove
     * an expired sign-in: for example `/api/live/auth` rejects a banned channel like this, and a
     * brief server error on restart looks exactly the same. Only a cross-check against a pure
     * login endpoint decides; only if it too is rejected is the cookie deleted.
     * If the server itself deleted the cookie (Set-Cookie), the session is definitely gone.
     */
    private fun sessionLost(): Boolean {
        if (!cookieJar.hasSession()) return true
        val stamp = cookieJar.stamp()
        val lost = try {
            api.newCall(get(url(SESSION_CHECK_PATH))).execute().use { resp ->
                when {
                    resp.code == 401 -> true
                    resp.isRedirect ->
                        Parsing.redirectPath(resp.request.url, resp.header("Location")).orEmpty().startsWith("/login")
                    else -> false
                }
            }
        } catch (e: IOException) {
            logError("Session check: network error, sign-in is retained", e)
            false
        }
        if (lost) cookieJar.clearIfStill(stamp)
        // Signed in again meanwhile: the rejection concerned the old session only.
        return lost && !cookieJar.hasSession()
    }

    /** Cross-check for places outside the client (e.g. 401 from media retrieval); deletes the cookie on confirmation. */
    suspend fun sessionExpired(): Boolean = withContext(Dispatchers.IO) { sessionLost() }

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
                        if (path.startsWith("/login") && sessionLost()) {
                            ProgressResult.LoggedOut
                        } else {
                            ProgressResult.Failed("Redirect to $path")
                        }
                    }
                    resp.isSuccessful -> ProgressResult.Ok(Parsing.progressItems(resp.body.string()))
                    resp.code == 401 ->
                        if (sessionLost()) ProgressResult.LoggedOut else ProgressResult.Failed("Rejected (401)")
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
                            if (path.startsWith("/login")) sessionLost()
                            logError("POST /api/app/progress: redirect to $path", null)
                            null
                        }
                        resp.code == 403 -> {
                            retry = true
                            null
                        }
                        resp.code == 401 -> {
                            sessionLost()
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

    private suspend fun <T> getLiveJson(u: HttpUrl, refusals: Boolean = false, parse: (String) -> T): LiveResult<T> =
        withContext(Dispatchers.IO) {
            try {
                api.newCall(appRequest(get(u))).executeCancellable { resp ->
                    val result = resp.toLiveResult(refusals, parse)
                    if (result is LiveResult.LoggedOut && !sessionLost()) {
                        LiveResult.Failed("No access to this channel")
                    } else {
                        result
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

    /** With this header, admin routes answer with JSON instead of a redirect. */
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

    /** Alert switches of the signed-in account; [TwitchError.NotFound] on servers without them. */
    suspend fun twitchAlerts(): TwitchResult<AccountAlerts> = twitchGet(twitchUrl("alerts"), TwitchParsing::alerts)

    suspend fun setTwitchAlert(login: String, on: Boolean): TwitchResult<Unit> {
        require(TwitchParsing.isLogin(login)) { "invalid login" }
        return twitchWrite("PUT", twitchUrl("alerts/$login", "on" to if (on) "1" else "0"))
    }

    private suspend fun <T> twitchGet(u: HttpUrl, parse: (String) -> T): TwitchResult<T> = twitchCall(u) {
        api.newCall(appRequest(get(u))).executeCancellable { twitchResponse(it, parse) }
    }

    /** Writing call with a CSRF token; if it is stale, a fresh one is fetched once. */
    private suspend fun twitchWrite(method: String, u: HttpUrl): TwitchResult<Unit> = twitchCall(u) {
        repeat(2) { attempt ->
            val token = csrfToken ?: fetchCsrf() ?: return@twitchCall TwitchResult.Failed(TwitchError.LoggedOut)
            val req = appRequest(get(u)).newBuilder()
                .header("X-CSRFToken", token)
                .header("X-Requested-With", "XMLHttpRequest")
                .method(method, ByteArray(0).toRequestBody(null))
                .build()
            val result = api.newCall(req).executeCancellable { resp ->
                // "forbidden" is the role; every other 403 is a stale token.
                val body = if (resp.code == 403) resp.body.string() else null
                when {
                    body == null -> twitchResponse(resp) { }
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

    private fun <T> twitchResponse(resp: Response, parse: (String) -> T): TwitchResult<T> {
        if (resp.isRedirect) {
            val path = Parsing.redirectPath(resp.request.url, resp.header("Location")).orEmpty()
            return TwitchResult.Failed(
                when {
                    path.startsWith("/login") -> if (sessionLost()) TwitchError.LoggedOut else TwitchError.Unavailable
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
                resp.code == 401 -> if (sessionLost()) TwitchError.LoggedOut else TwitchError.Forbidden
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

    // ---- Clips -------------------------------------------------------------------------------

    /**
     * Starts an instant clip on the server (`POST /clip/instant/<channel>`).
     * Without [vodFilename]: the last 30 s of the live stream. With: section around [positionSec].
     */
    override suspend fun startClip(channel: String, vodFilename: String?, positionSec: Double?): ClipResult {
        val fields = buildMap {
            put("source", if (vodFilename == null) "live" else "vod")
            if (vodFilename != null) put("filename", vodFilename)
            if (positionSec != null && positionSec.isFinite() && positionSec >= 0.0) {
                put("position", BigDecimal.valueOf(positionSec).setScale(2, java.math.RoundingMode.HALF_UP).toPlainString())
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
            return if (p.startsWith("/login") && sessionLost()) {
                ClipResult.LoggedOut
            } else {
                ClipResult.Forbidden
            }
        }
        if (resp.code == 401) return if (sessionLost()) ClipResult.LoggedOut else ClipResult.Forbidden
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
                    val result = api.newCall(req).executeCancellable { resp ->
                        when {
                            resp.isRedirect -> {
                                val p = Parsing.redirectPath(resp.request.url, resp.header("Location")).orEmpty()
                                if (p.startsWith("/login")) SlotResult.LoggedOut else SlotResult.Failed("Redirect to $p")
                            }
                            resp.code == 403 -> null
                            resp.code == 401 -> SlotResult.LoggedOut
                            else -> Parsing.slot(resp.code, resp.body.string(), resp.header("Retry-After"))
                        }
                    }
                    if (result != null) {
                        if (result is SlotResult.LoggedOut && !sessionLost()) {
                            return@withContext SlotResult.Failed("Rejected, but sign-in is valid")
                        }
                        return@withContext result
                    }
                    csrfToken = null
                }
                SlotResult.Failed("Access denied (403)")
            } catch (e: IOException) {
                // Cancelled (player closed, different VOD): the hanging call must not hold up the next slot.
                coroutineContext.ensureActive()
                logError("POST $path: network error", e)
                SlotResult.Failed("No connection to the server")
            }
        }

    private suspend fun <T> getJson(u: HttpUrl, parse: (String) -> T): ApiResult<T> =
        withContext(Dispatchers.IO) {
            try {
                api.newCall(get(u)).executeCancellable { resp ->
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
                    if (result is ApiResult.LoggedOut && !sessionLost()) ApiResult.Forbidden else result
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

    companion object {
        private const val TAG = "StreamVaultApi"
        private const val USER_AGENT = "StreamVaultDesktop"
        private const val PROGRESS_PATH = "/api/app/progress"
        /** Pure login endpoint for the cross-check in [sessionLost]; responds with 401 when not signed in. */
        private const val SESSION_CHECK_PATH = "/api/app/channels"
        private const val PROGRESS_UNSUPPORTED_PAUSE_MS = 10 * 60_000L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        /**
         * Only for fetching the CSRF token: if the User-Agent contains "android"/"mobile", the
         * server returns the mobile home page, which has no `<meta name="csrf-token">`.
         */
        private const val TOKEN_PAGE_USER_AGENT = "StreamVaultApp"
    }
}
