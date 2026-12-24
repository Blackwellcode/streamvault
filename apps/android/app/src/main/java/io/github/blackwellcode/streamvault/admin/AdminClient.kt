package io.github.blackwellcode.streamvault.admin

import android.util.Log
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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Admin calls against StreamVault in app mode (`X-StreamVault-App: 1`).
 * [http] must carry the session cookie and must not follow redirects.
 * Write calls run sequentially and send the CSRF token as both a header and a form field.
 */
class AdminClient(
    private val server: () -> HttpUrl,
    private val http: OkHttpClient,
    private val logError: (String, Throwable?) -> Unit = { msg, e -> Log.e(TAG, msg, e) },
) {
    constructor(baseUrl: HttpUrl, http: OkHttpClient, logError: (String, Throwable?) -> Unit = { msg, e -> Log.e(TAG, msg, e) }) :
        this({ baseUrl }, http, logError)

    @Volatile private var csrfToken: String? = null
    private val writeLock = Mutex()

    /** Restart, backup and image upload take longer than the usual timeouts. */
    private val slowHttp: OkHttpClient by lazy {
        http.newBuilder().readTimeout(150, TimeUnit.SECONDS).writeTimeout(120, TimeUnit.SECONDS).build()
    }

    suspend fun overview(): AdminResult<AdminOverview> = get(path("api", "app", "admin", "overview")) { body ->
        AdminParsing.csrfToken(body)?.let { csrfToken = it }
        AdminParsing.overview(body)
    }

    suspend fun users(): AdminResult<List<AdminUser>> = get(path("api", "admin", "users"), AdminParsing::users)
    suspend fun groups(): AdminResult<List<AdminGroup>> = get(path("api", "admin", "groups"), AdminParsing::groups)

    /**
     * Form POST to an existing admin route; [segments] are unencoded path parts.
     * [xhr] sends `X-Requested-With` so routes like `/vod/delete` return their own JSON
     * (`success`, `message`) instead of a redirect that only carries errors as msg.
     * [slow] is for routes that answer only once the work is done.
     */
    suspend fun post(
        segments: List<String>,
        fields: Map<String, String> = emptyMap(),
        xhr: Boolean = false,
        slow: Boolean = false,
    ): AdminResult<ActionOutcome> {
        if (hasInvalidSegment(segments)) return AdminResult.Failed(INVALID_NAME)
        return send(path(*segments.toTypedArray()), xhr, slow) { token ->
            val form = FormBody.Builder().add("csrf_token", token)
            fields.forEach { (k, v) -> form.add(k, v) }
            "POST" to form.build()
        }
    }

    /** Image as a multipart POST; [fileField] is the field name the route expects. */
    suspend fun upload(
        segments: List<String>,
        fields: Map<String, String>,
        fileField: String,
        filename: String,
        mime: String,
        bytes: ByteArray,
    ): AdminResult<ActionOutcome> {
        if (hasInvalidSegment(segments)) return AdminResult.Failed(INVALID_NAME)
        return send(path(*segments.toTypedArray()), xhr = false, slow = true) { token ->
            val body = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("csrf_token", token)
            fields.forEach { (k, v) -> body.addFormDataPart(k, v) }
            body.addFormDataPart(fileField, filename, bytes.toRequestBody(mime.toMediaType()))
            "POST" to body.build()
        }
    }

    /** Clears the CSRF token (sign out, account switch). */
    fun forgetSession() {
        csrfToken = null
    }

    /** Empty parts and dot segments would be resolved by OkHttp and hit a different route. */
    private fun hasInvalidSegment(segments: List<String>) = segments.any { it.isBlank() || it == "." || it == ".." }

    /** JSON call to `/api/admin/...` (POST, PUT, DELETE). */
    suspend fun json(method: String, segments: List<String>, body: JSONObject?): AdminResult<ActionOutcome> {
        require(method in JSON_METHODS) { "Method $method not allowed" }
        if (hasInvalidSegment(segments)) return AdminResult.Failed(INVALID_NAME)
        return send(path(*segments.toTypedArray()), xhr = false) { token ->
            val payload = (body ?: JSONObject()).put("csrf_token", token).toString()
            method to payload.toRequestBody(JSON_MEDIA_TYPE)
        }
    }

    private fun path(vararg segments: String): HttpUrl = server().newBuilder()
        .encodedPath("/")
        .apply { segments.forEach { addPathSegment(it) } }
        .build()

    /** Route only for logging; usernames and IP addresses may follow it. */
    private fun logPath(u: HttpUrl) = u.pathSegments.take(2).joinToString("/", prefix = "/")

    private fun request(u: HttpUrl): Request.Builder = Request.Builder()
        .url(u)
        .header("User-Agent", USER_AGENT)
        .header("Accept", "application/json")
        .header(APP_HEADER, "1")

    private suspend fun <T> get(u: HttpUrl, parse: (String) -> T): AdminResult<T> = withContext(Dispatchers.IO) {
        try {
            http.newCall(request(u).get().build()).executeCancellable { resp ->
                val body = resp.body.string()
                when {
                    resp.code == 200 -> AdminResult.Ok(parse(body))
                    else -> failure(resp, body)
                }
            }
        } catch (e: IOException) {
            coroutineContext.ensureActive()
            logError("GET ${logPath(u)}: network error", e)
            AdminResult.Failed("No connection to the server")
        } catch (e: JSONException) {
            // Omit the exception: org.json writes the entire response (IPs, tokens) into the message.
            logError("GET ${logPath(u)}: response is not valid JSON", null)
            AdminResult.Failed("Invalid response from the server")
        }
    }

    private suspend fun send(
        u: HttpUrl,
        xhr: Boolean,
        slow: Boolean = false,
        build: (token: String) -> Pair<String, RequestBody>,
    ): AdminResult<ActionOutcome> = writeLock.withLock {
        withContext(Dispatchers.IO) {
            try {
                // Two attempts: a 403 without "forbidden" means "CSRF token stale", so fetch a fresh one.
                repeat(2) {
                    val token = csrfToken ?: fetchCsrf() ?: return@withContext AdminResult.LoggedOut
                    val (method, body) = build(token)
                    val req = request(u).header("X-CSRFToken", token).method(method, body)
                        .apply { if (xhr) header("X-Requested-With", "XMLHttpRequest") }
                        .build()
                    var retry = false
                    val result = (if (slow) slowHttp else http).newCall(req).executeCancellable { resp ->
                        val text = resp.body.string()
                        when {
                            resp.code in 200..299 -> AdminResult.Ok(AdminParsing.outcome(true, text))
                            resp.code == 403 && AdminParsing.errorCode(text) != "forbidden" -> {
                                retry = true
                                null
                            }
                            resp.code == 400 && AdminParsing.isActionReply(text) ->
                                AdminResult.Ok(AdminParsing.outcome(false, text))
                            else -> failure(resp, text)
                        }
                    }
                    if (!retry && result != null) return@withContext result
                    csrfToken = null
                }
                AdminResult.Failed("Access denied (CSRF)")
            } catch (e: IOException) {
                coroutineContext.ensureActive()
                logError("${logPath(u)}: network error", e)
                AdminResult.Failed("No connection to the server")
            }
        }
    }

    /** Fetches a fresh token via `/api/app/channels`; null = signed out. */
    private suspend fun fetchCsrf(): String? {
        val req = request(path("api", "app", "channels")).get().build()
        return http.newCall(req).executeCancellable { resp ->
            when (resp.code) {
                200 -> AdminParsing.csrfToken(resp.body.string())
                    ?: throw IOException("Response without CSRF token")
                401 -> null
                else -> throw IOException("CSRF token: HTTP ${resp.code}")
            }
        }.also { csrfToken = it }
    }

    private fun failure(resp: Response, body: String): AdminResult<Nothing> {
        val code = AdminParsing.errorCode(body)
        return when {
            resp.code == 401 -> AdminResult.LoggedOut
            resp.code == 403 -> AdminResult.Forbidden
            // Without the patch, the server redirects admin routes or does not know the overview.
            resp.isRedirect -> AdminResult.NotSupported
            resp.code == 404 && code == null -> AdminResult.NotSupported
            resp.code == 429 -> AdminResult.Failed("Too many requests, please wait a moment")
            else -> AdminResult.Failed(
                AdminParsing.outcome(false, body).message?.takeUnless { it.startsWith("http_") }
                    ?: "Server error (HTTP ${resp.code})",
            )
        }
    }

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
        const val APP_HEADER = "X-StreamVault-App"
        private const val TAG = "StreamVaultAdmin"
        private const val USER_AGENT = "StreamVaultAndroid"
        private val JSON_METHODS = setOf("POST", "PUT", "DELETE")
        private const val INVALID_NAME = "Invalid name."
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
