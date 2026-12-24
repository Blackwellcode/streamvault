package io.github.blackwellcode.streamvault.desktop.media

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.logging.Level
import java.util.logging.Logger

/**
 * Local HTTP proxy for libVLC.
 *
 * libVLC cannot send the server's session cookie. VLC therefore plays
 * `http://127.0.0.1:<port>/<secret>/<path>` and this proxy forwards the request
 * to the upstream server through [client], whose CookieJar adds the login cookie.
 * Range requests are passed through so VOD seeking works. HLS playlists are
 * rewritten so that every segment URL points back to the proxy.
 *
 * Only GET and HEAD are forwarded; every path must start with the random
 * [secret], so other local processes cannot use the logged-in session.
 */
class MediaProxy(
    private val client: OkHttpClient,
    private val upstream: () -> HttpUrl,
) : AutoCloseable {
    constructor(client: OkHttpClient, upstreamBase: HttpUrl) : this(client, { upstreamBase })

    private val upstreamBase: HttpUrl get() = upstream()

    private val log = Logger.getLogger(MediaProxy::class.java.name)
    private val secret: String = randomSecret()
    private var server: HttpServer? = null

    val port: Int get() = server?.address?.port ?: error("MediaProxy not started")

    fun start(): MediaProxy {
        val s = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        s.createContext("/") { exchange -> handle(exchange) }
        s.executor = Executors.newCachedThreadPool { r ->
            Thread(r, "media-proxy").apply { isDaemon = true }
        }
        s.start()
        server = s
        return this
    }

    /** Proxy URL for an upstream path or absolute upstream URL. */
    fun proxyUrl(upstream: String): String {
        val target = upstreamBase.resolve(upstream) ?: error("Invalid URL: $upstream")
        return toProxy(target) ?: error("Foreign host: ${target.host}")
    }

    private fun toProxy(target: HttpUrl): String? {
        if (target.host != upstreamBase.host || target.scheme != upstreamBase.scheme || target.port != upstreamBase.port) return null
        val query = target.encodedQuery?.let { "?$it" } ?: ""
        return "http://127.0.0.1:$port/$secret${target.encodedPath}$query"
    }

    private fun handle(exchange: HttpExchange) {
        try {
            exchange.use { ex -> forward(ex) }
        } catch (e: IOException) {
            // VLC closes connections while seeking; that is expected.
            log.log(Level.FINE, "Proxy connection aborted: ${e.message}")
        }
    }

    /**
     * Fetches [request] and retries short server errors: when a worker process of the server restarts, the
     * reverse proxy answers with a single 502, and libVLC then ends the whole live stream.
     * Timeouts are not retried, they have already taken long enough.
     */
    private fun fetch(request: Request): Response {
        for (delayMs in RETRY_DELAYS_MS) {
            val reason = try {
                val response = client.newCall(request).execute()
                if (response.code !in RETRY_CODES) return response
                response.close()
                "HTTP ${response.code}"
            } catch (e: InterruptedIOException) {
                throw e
            } catch (e: IOException) {
                e.toString()
            }
            log.warning("Media request ${request.url.encodedPath} is retried ($reason)")
            Thread.sleep(delayMs)
        }
        return client.newCall(request).execute()
    }

    private fun forward(ex: HttpExchange) {
        val method = ex.requestMethod
        if (method != "GET" && method != "HEAD") {
            ex.sendResponseHeaders(405, -1)
            return
        }
        val rawPath = ex.requestURI.rawPath ?: ""
        val prefix = "/$secret/"
        if (!rawPath.startsWith(prefix)) {
            ex.sendResponseHeaders(403, -1)
            return
        }
        val upstreamPath = "/" + rawPath.removePrefix(prefix)
        val targetUrl = upstreamBase.newBuilder()
            .encodedPath(upstreamPath)
            .encodedQuery(ex.requestURI.rawQuery)
            .build()

        val builder = Request.Builder().url(targetUrl)
        if (method == "HEAD") builder.head()
        for (name in FORWARDED_REQUEST_HEADERS) {
            ex.requestHeaders.getFirst(name)?.let { builder.header(name, it) }
        }

        val response = try {
            fetch(builder.build())
        } catch (e: IOException) {
            log.log(Level.WARNING, "Upstream unreachable for media proxy", e)
            ex.sendResponseHeaders(502, -1)
            return
        }
        response.use { resp ->
            val contentType = resp.header("Content-Type").orEmpty()
            val isPlaylist = isPlaylist(targetUrl, contentType)
            for (name in FORWARDED_RESPONSE_HEADERS) {
                // HttpServer sets Content-Length itself from sendResponseHeaders; only HEAD passes it through.
                if (name == "Content-Length" && method != "HEAD") continue
                resp.header(name)?.let { ex.responseHeaders.set(name, it) }
            }
            if (method == "HEAD" || resp.code == 204 || resp.code == 304) {
                ex.sendResponseHeaders(resp.code, -1)
                return
            }
            if (isPlaylist && resp.isSuccessful) {
                val text = resp.body.string()
                val bytes = rewritePlaylist(text, targetUrl) { toProxy(it) }.toByteArray(Charsets.UTF_8)
                ex.responseHeaders.set("Content-Type", "application/vnd.apple.mpegurl")
                ex.sendResponseHeaders(resp.code, bytes.size.toLong())
                ex.responseBody.write(bytes)
                return
            }
            // HttpServer: 0 means chunked, -1 means empty body.
            val length = resp.body.contentLength()
            val responseLength = when {
                length > 0 -> length
                length == 0L -> -1L
                else -> 0L
            }
            ex.sendResponseHeaders(resp.code, responseLength)
            if (responseLength == -1L) return
            resp.body.byteStream().use { input -> input.copyTo(ex.responseBody, 64 * 1024) }
        }
    }

    override fun close() {
        server?.stop(0)
        server = null
    }

    companion object {
        private val RETRY_CODES = setOf(502, 503, 504)

        /** Pauses before the second and third attempt. */
        private val RETRY_DELAYS_MS = longArrayOf(150, 500)

        private val FORWARDED_REQUEST_HEADERS = listOf("Range", "If-Range", "Accept")
        private val FORWARDED_RESPONSE_HEADERS = listOf(
            "Content-Type", "Content-Length", "Content-Range", "Accept-Ranges",
            "Last-Modified", "ETag", "Cache-Control",
        )

        private fun randomSecret(): String {
            val bytes = ByteArray(24)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }

        fun isPlaylist(url: HttpUrl, contentType: String): Boolean =
            url.encodedPath.endsWith(".m3u8") ||
                contentType.contains("mpegurl", ignoreCase = true)

        private val URI_ATTR = Regex("URI=\"([^\"]+)\"")

        /**
         * Rewrites every URI line and every `URI="…"` attribute of an HLS playlist.
         * References are resolved against [playlistUrl]; same-host targets are mapped
         * through [mapper]. Foreign hosts are left unchanged.
         */
        fun rewritePlaylist(text: String, playlistUrl: HttpUrl, mapper: (HttpUrl) -> String?): String {
            fun map(ref: String): String {
                val resolved = playlistUrl.resolve(ref) ?: return ref
                return mapper(resolved) ?: ref
            }
            return text.lineSequence().joinToString("\n") { line ->
                val trimmed = line.trim()
                when {
                    trimmed.isEmpty() -> line
                    trimmed.startsWith("#") -> URI_ATTR.replace(line) { m -> "URI=\"${map(m.groupValues[1])}\"" }
                    else -> map(trimmed)
                }
            }
        }
    }
}
