package io.github.blackwellcode.streamvault.admin

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.MultipartBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject
import io.github.blackwellcode.streamvault.data.executeCancellable
import io.github.blackwellcode.streamvault.platform.Log
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Admin calls against StreamVault in app mode (`X-StreamVault-App: 1`).
 * [http] must carry the session cookie and must not follow redirects.
 * Write calls run sequentially and send the CSRF token as header and form field.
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
     */
    suspend fun post(
        segments: List<String>,
        fields: Map<String, String> = emptyMap(),
        xhr: Boolean = false,
    ): AdminResult<ActionOutcome> {
        if (hasInvalidSegment(segments)) return AdminResult.Failed(INVALID_NAME)
        return send(path(*segments.toTypedArray()), http, xhr) { token ->
            val form = FormBody.Builder().add("csrf_token", token)
            fields.forEach { (k, v) -> form.add(k, v) }
            "POST" to form.build()
        }
    }

    /** Multipart upload ([file] as field [fileField]) to an admin route, without a time limit for large files. */
    suspend fun upload(
        segments: List<String>,
        fields: Map<String, String>,
        fileField: String,
        file: File,
    ): AdminResult<ActionOutcome> {
        if (hasInvalidSegment(segments)) return AdminResult.Failed(INVALID_NAME)
        if (!file.isFile) return AdminResult.Failed("File not found.")
        return send(path(*segments.toTypedArray()), uploadHttp, xhr = false) { token ->
            val body = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("csrf_token", token)
            fields.forEach { (k, v) -> body.addFormDataPart(k, v) }
            body.addFormDataPart(fileField, file.name, file.asRequestBody(mimeType(file.name)))
            "POST" to body.build()
        }
    }

    /** Uploads take longer than normal calls; read and write times are generously set, separately. */
    private val uploadHttp: OkHttpClient by lazy {
        http.newBuilder()
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .writeTimeout(UPLOAD_TIMEOUT_MIN, TimeUnit.MINUTES)
            .readTimeout(UPLOAD_TIMEOUT_MIN, TimeUnit.MINUTES)
            .build()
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
        return send(path(*segments.toTypedArray()), http, xhr = false) { token ->
            val payload = (body ?: JSONObject()).put("csrf_token", token).toString()
            method to payload.toRequestBody(JSON_MEDIA_TYPE)
        }
    }

    private fun path(vararg segments: String): HttpUrl = server().newBuilder()
        .encodedPath("/")
        .apply { segments.forEach { addPathSegment(it) } }
        .build()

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
            logError("GET ${u.encodedPath}: network error", e)
            AdminResult.Failed("No connection to the server")
        } catch (e: JSONException) {
            logError("GET ${u.encodedPath}: response is not valid JSON", e)
            AdminResult.Failed("Invalid response from the server")
        }
    }

    private suspend fun send(
        u: HttpUrl,
        client: OkHttpClient,
        xhr: Boolean,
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
                    val result = client.newCall(req).executeCancellable { resp ->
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
                logError("${u.encodedPath}: network error", e)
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

    companion object {
        const val APP_HEADER = "X-StreamVault-App"
        private const val TAG = "StreamVaultAdmin"
        private const val USER_AGENT = "StreamVaultDesktop"
        private val JSON_METHODS = setOf("POST", "PUT", "DELETE")
        private const val INVALID_NAME = "Invalid name."
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val UPLOAD_TIMEOUT_MIN = 30L

        internal fun mimeType(name: String) = when (name.substringAfterLast('.', "").lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "pdf" -> "application/pdf"
            "zip" -> "application/zip"
            "txt" -> "text/plain"
            else -> "application/octet-stream"
        }.toMediaType()
    }
}
