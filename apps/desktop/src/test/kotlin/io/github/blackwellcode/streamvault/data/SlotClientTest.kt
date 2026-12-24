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

/** JVM tests for the viewer slot functions (claim/heartbeat/release) in [StreamVaultClient]. */
class SlotClientTest {

    private lateinit var server: MockWebServer
    private lateinit var jar: SessionCookieJar
    private lateinit var client: StreamVaultClient
    private var serverClosed = false

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        serverClosed = false
        val base = server.url("/")
        jar = SessionCookieJar(server.hostName, InMemoryCookieStorage(), requireHttps = false)
        client = StreamVaultClient(baseUrl = base, cookieJar = jar, logError = { _, _ -> })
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

    private fun metaHtml(token: String): String =
        """<html><head><meta name="csrf-token" content="$token"></head></html>"""

    private fun pathOf(line: String): String = line.substringAfter(' ').substringBefore(' ')

    private val grantedBody = """{"ok":true,"code":"ok","heartbeat_sec":15}"""

    @Test
    fun claimSlotSuccessSendsMetaTokenAndEncodedFields() = runTest {
        enqueue(200, metaHtml("TOKEN"))
        enqueue(200, grantedBody)

        val result = client.claimSlot("streamvault", "Café World.mp4")

        assertEquals(SlotResult.Granted(15), result)

        val get = server.takeRequest()
        assertEquals("GET", get.method)
        assertEquals("/", pathOf(get.requestLine))

        val post = server.takeRequest()
        assertEquals("POST", post.method)
        assertEquals("/api/vod/slot", pathOf(post.requestLine))
        assertEquals("TOKEN", post.headers["X-CSRFToken"])
        val body = post.body?.utf8() ?: ""
        assertTrue(body.contains("csrf_token=TOKEN"))
        assertTrue(body.contains("streamer=streamvault"))
        assertTrue(body.contains("filename=Caf%C3%A9+World.mp4"))
    }

    @Test
    fun heartbeatReusesTokenWithoutNewGet() = runTest {
        enqueue(200, metaHtml("TOKEN"))
        enqueue(200, grantedBody)
        enqueue(200, grantedBody)

        assertEquals(SlotResult.Granted(15), client.claimSlot("streamvault", "a.mp4"))
        assertEquals(SlotResult.Granted(15), client.slotHeartbeat())

        val methods = (1..3).map { server.takeRequest().method }
        assertEquals(listOf("GET", "POST", "POST"), methods)
    }

    @Test
    fun claimSlotFullReturnsBusy() = runTest {
        enqueue(200, metaHtml("TOKEN"))
        enqueue(
            429,
            """{"ok":false,"code":"full","message":"All slots taken","retry_after":30}""",
            "Retry-After" to "30",
        )

        val result = client.claimSlot("streamvault", "a.mp4")

        assertEquals(SlotResult.Busy(retryAfterSec = 30, message = "All slots taken"), result)
    }

    @Test
    fun claimSlotRetriesOnceAfter403WithFreshToken() = runTest {
        enqueue(200, metaHtml("OLD"))
        enqueue(403)
        enqueue(200, metaHtml("NEW"))
        enqueue(200, grantedBody)

        val result = client.claimSlot("streamvault", "a.mp4")

        assertEquals(SlotResult.Granted(15), result)

        val firstGet = server.takeRequest()
        assertEquals("GET", firstGet.method)
        val firstPost = server.takeRequest()
        assertEquals("POST", firstPost.method)
        assertEquals("OLD", firstPost.headers["X-CSRFToken"])

        val secondGet = server.takeRequest()
        assertEquals("GET", secondGet.method)
        val secondPost = server.takeRequest()
        assertEquals("POST", secondPost.method)
        assertEquals("NEW", secondPost.headers["X-CSRFToken"])
        assertTrue((secondPost.body?.utf8() ?: "").contains("csrf_token=NEW"))
    }

    @Test
    fun claimSlotFailsAfterTwo403() = runTest {
        enqueue(200, metaHtml("A"))
        enqueue(403)
        enqueue(200, metaHtml("B"))
        enqueue(403)

        val result = client.claimSlot("streamvault", "a.mp4")

        assertTrue(result is SlotResult.Failed)
        assertEquals(4, server.requestCount)
    }

    @Test
    fun claimSlotRedirectToLoginLogsOutAndClearsJar() = runTest {
        val seed = Cookie.Builder()
            .name(SessionCookieJar.SESSION_COOKIE)
            .value("seed")
            .hostOnlyDomain(server.hostName)
            .path("/")
            .expiresAt(System.currentTimeMillis() + 60_000L)
            .build()
        jar.saveFromResponse(server.url("/"), listOf(seed))
        assertTrue(jar.hasSession())

        enqueue(200, metaHtml("TOKEN"))
        enqueue(302, "", "Location" to "/login")
        enqueue(401) // Cross-check: session really expired

        val result = client.claimSlot("streamvault", "a.mp4")

        assertEquals(SlotResult.LoggedOut, result)
        assertFalse(jar.hasSession())
        assertTrue(jar.loadForRequest(server.url("/")).isEmpty())
    }

    @Test
    fun missingMetaTokenFailsWithoutPost() = runTest {
        // A page without a token does not prove a sign-out (e.g. an error page): no LoggedOut, the cookie stays.
        enqueue(200, "<html><body>no token</body></html>")

        val result = client.claimSlot("streamvault", "a.mp4")

        assertTrue(result is SlotResult.Failed)
        assertEquals(1, server.requestCount)
        assertEquals("GET", server.takeRequest().method)
    }

    @Test
    fun networkFailureReturnsFailedWithoutCrash() = runTest {
        server.close()
        serverClosed = true

        val result = client.claimSlot("streamvault", "a.mp4")

        assertTrue(result is SlotResult.Failed)
    }

    @Test
    fun parsingClampsHeartbeatIntoRange() {
        assertEquals(SlotResult.Granted(5), Parsing.slot(200, """{"ok":true,"heartbeat_sec":2}""", null))
        assertEquals(SlotResult.Granted(60), Parsing.slot(200, """{"ok":true,"heartbeat_sec":120}""", null))
        assertEquals(SlotResult.Granted(15), Parsing.slot(200, """{"ok":true}""", null))
    }

    @Test
    fun parsing429WithNonJsonBodyUsesRetryAfterHeader() {
        val result = Parsing.slot(429, "<html>too many</html>", "30")
        assertEquals(SlotResult.Busy(30, "All viewer slots are taken."), result)
    }

    @Test
    fun parsing200WithNonJsonBodyIsFailed() {
        val result = Parsing.slot(200, "broken", null)
        assertTrue(result is SlotResult.Failed)
    }

    private fun seedSession() {
        val seed = Cookie.Builder()
            .name(SessionCookieJar.SESSION_COOKIE)
            .value("seed")
            .hostOnlyDomain(server.hostName)
            .path("/")
            .expiresAt(System.currentTimeMillis() + 60_000L)
            .build()
        jar.saveFromResponse(server.url("/"), listOf(seed))
    }

    @Test
    fun startPageRedirectToLoginLogsOutClearsJarWithoutPost() = runTest {
        seedSession()
        enqueue(302, "", "Location" to "/login?next=/")

        val result = client.claimSlot("streamvault", "a.mp4")

        assertEquals(SlotResult.LoggedOut, result)
        assertFalse(jar.hasSession())
        assertEquals(1, server.requestCount)
    }

    @Test
    fun claim401LogsOutAndClearsJar() = runTest {
        seedSession()
        enqueue(200, metaHtml("TOKEN"))
        enqueue(401, """{"ok":false,"error":"Session expired"}""")
        enqueue(401) // Cross-check: session really expired

        assertEquals(SlotResult.LoggedOut, client.claimSlot("streamvault", "a.mp4"))
        assertFalse(jar.hasSession())
    }

    @Test
    fun releasePostsToReleaseEndpointWithToken() = runTest {
        enqueue(200, metaHtml("TOKEN"))
        enqueue(200, """{"ok":true}""")

        client.releaseSlot()

        server.takeRequest()
        val post = server.takeRequest()
        assertEquals("POST", post.method)
        assertEquals("/api/vod/slot/release", post.url.encodedPath)
        assertEquals("TOKEN", post.headers["X-CSRFToken"])
    }

    @Test
    fun logoutReleasesSlotBeforeLogout() = runTest {
        seedSession()
        enqueue(200, metaHtml("TOKEN"))
        enqueue(200, """{"ok":true}""")
        enqueue(302, "", "Location" to "/login")

        client.logout()

        assertEquals("GET", server.takeRequest().method)
        assertEquals("/api/vod/slot/release", server.takeRequest().url.encodedPath)
        assertEquals("/logout", server.takeRequest().url.encodedPath)
        assertFalse(jar.hasSession())
    }

    @Test
    fun parsingOkFalseWithoutStatus429IsFailedNotBusy() {
        val r200 = Parsing.slot(200, """{"ok":false,"message":"Broken"}""", null)
        assertEquals(SlotResult.Failed("Broken"), r200)
        val r404 = Parsing.slot(404, """{"ok":false}""", null)
        assertTrue(r404 is SlotResult.Failed)
        val r500 = Parsing.slot(500, """{"ok":false,"message":"x"}""", null)
        assertTrue(r500 is SlotResult.Failed)
    }

    @Test
    fun parsing429JsonWithoutHeaderUsesBodyRetryAfter() {
        assertEquals(
            SlotResult.Busy(45, "Full"),
            Parsing.slot(429, """{"ok":false,"message":"Full","retry_after":45}""", null),
        )
    }

    @Test
    fun tokenRequestUsesUserAgentWithoutMobileMarkers() = runTest {
        // The server returns a home page without a CSRF meta tag when the User-Agent contains "android"/"mobile".
        enqueue(200, metaHtml("TOKEN"))
        enqueue(200, grantedBody)

        client.claimSlot("streamvault", "a.mp4")

        val ua = server.takeRequest().headers["User-Agent"].orEmpty().lowercase()
        assertFalse(ua.contains("android") || ua.contains("mobile") || ua.contains("iphone"))
    }
}
