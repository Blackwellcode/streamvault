package io.github.blackwellcode.streamvault.data

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Cookie
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LiveClientTest {

    private lateinit var server: MockWebServer
    private lateinit var jar: SessionCookieJar
    private lateinit var client: StreamVaultClient
    private var serverClosed = false

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        serverClosed = false
        jar = SessionCookieJar(server.hostName, InMemoryCookieStorage(), requireHttps = false)
        client = StreamVaultClient(baseUrl = server.url("/"), cookieJar = jar, logError = { _, _ -> })
    }

    @After
    fun tearDown() {
        if (!serverClosed) {
            try {
                server.close()
            } catch (_: IllegalStateException) {
                // Server was already closed.
            }
        }
    }

    private fun enqueue(
        code: Int,
        body: String = "",
        vararg headers: Pair<String, String>,
    ) {
        val builder = MockResponse.Builder().code(code)
        if (body.isNotEmpty()) builder.body(body)
        for ((name, value) in headers) builder.addHeader(name, value)
        server.enqueue(builder.build())
    }

    private fun seedSessionCookie() {
        val seed = Cookie.Builder()
            .name(SessionCookieJar.SESSION_COOKIE)
            .value("seed")
            .hostOnlyDomain(server.hostName)
            .path("/")
            .expiresAt(System.currentTimeMillis() + 60_000L)
            .build()
        jar.saveFromResponse(server.url("/"), listOf(seed))
        assertTrue(jar.hasSession())
    }

    private fun requestPath(): String {
        val request = server.takeRequest()
        return request.requestLine.substringAfter(' ').substringBefore(' ')
    }

    @Test
    fun liveReadyOkParsesStatusAndSendsTimestamp() = runTest {
        val body = """
            {"ok":true,"ready":true,"twitch_live":false,"title":"Title","game_name":"Game",
             "viewer_count":3,"playlist_url":"/live/samplechannel/stream.m3u8"}
        """.trimIndent()
        enqueue(200, body)

        val result = client.liveReady("samplechannel")

        val status = (result as LiveResult.Ok<LiveStatus>).value
        assertTrue(status.ready)
        assertEquals(false, status.twitchLive)
        assertEquals("Title", status.title)
        assertEquals("Game", status.game)
        assertEquals(3, status.viewers)
        assertEquals(server.url("/live/samplechannel/stream.m3u8").toString(), status.playlistUrl)
        val path = requestPath()
        assertTrue(path.startsWith("/api/live/ready/samplechannel?t="))
        assertTrue(path.substringAfter("?t=").toLong() > 0L)
    }

    @Test
    fun liveReadyUnauthorizedLogsOutAndClearsSession() = runTest {
        seedSessionCookie()
        enqueue(401)
        enqueue(401) // Cross-check: session really expired

        assertEquals(LiveResult.LoggedOut, client.liveReady("samplechannel"))
        assertFalse(jar.hasSession())
    }

    @Test
    fun liveReady401WithValidSessionKeepsLogin() = runTest {
        // Single channel rejected, cross-check shows a valid session: do not sign out.
        seedSessionCookie()
        enqueue(401)
        enqueue(200, """{"channels":[]}""")

        val result = client.liveReady("samplechannel")

        assertTrue(result is LiveResult.Failed)
        assertTrue(jar.hasSession())
        server.takeRequest()
        assertEquals("/api/app/channels", server.takeRequest().url.encodedPath)
    }

    @Test
    fun liveReadyRedirectToLoginLogsOutAndClearsSession() = runTest {
        seedSessionCookie()
        enqueue(302, "", "Location" to "/login?next=/api/live/ready/samplechannel")
        enqueue(401) // Cross-check: session really expired

        assertEquals(LiveResult.LoggedOut, client.liveReady("samplechannel"))
        assertFalse(jar.hasSession())
    }

    @Test
    fun liveReadyRedirectElsewhereIsFailure() = runTest {
        enqueue(302, "", "Location" to "/terms")

        val result = client.liveReady("samplechannel")

        assertTrue(result is LiveResult.Failed)
        assertEquals("Redirect to /terms", (result as LiveResult.Failed).reason)
    }

    @Test
    fun liveReadyNotFound() = runTest {
        enqueue(404)

        assertEquals(LiveResult.NotFound, client.liveReady("samplechannel"))
    }

    @Test
    fun liveReadyServerErrorIsFailure() = runTest {
        enqueue(500)

        val result = client.liveReady("samplechannel")

        assertTrue(result is LiveResult.Failed)
        assertEquals("HTTP 500", (result as LiveResult.Failed).reason)
    }

    @Test
    fun liveReadyInvalidJsonIsFailure() = runTest {
        enqueue(200, "broken")

        val result = client.liveReady("samplechannel")

        assertTrue(result is LiveResult.Failed)
        assertEquals("Invalid response from the server", (result as LiveResult.Failed).reason)
    }

    @Test
    fun liveChatOkEncodesChannelAndSince() = runTest {
        enqueue(200, """[{"t":1700000001,"user":"a","msg":"hello"}]""")

        val result = client.liveChat("a b", 1700000000.25)

        val lines = (result as LiveResult.Ok<List<LiveChatLine>>).value
        assertEquals(1, lines.size)
        assertEquals("hello", lines[0].msg)
        assertEquals("/chat/live/a%20b?since=1700000000.25", requestPath())
    }

    @Test
    fun liveChatNegativeSinceIsSentAsZero() = runTest {
        enqueue(200, "[]")

        client.liveChat("samplechannel", -5.0)

        assertEquals("/chat/live/samplechannel?since=0.0", requestPath())
    }

    @Test
    fun liveChatUnauthorizedLogsOut() = runTest {
        seedSessionCookie()
        enqueue(401)
        enqueue(401) // Cross-check: session really expired

        assertEquals(LiveResult.LoggedOut, client.liveChat("samplechannel", 0.0))
        assertFalse(jar.hasSession())
    }

    @Test
    fun liveChatNotFound() = runTest {
        enqueue(404)

        assertEquals(LiveResult.NotFound, client.liveChat("samplechannel", 0.0))
    }

    @Test
    fun livePlaylistUrlEncodesChannel() {
        val url = client.livePlaylistUrl("a b")

        assertEquals(server.url("/live/a%20b/stream.m3u8").toString(), url)
    }
}
