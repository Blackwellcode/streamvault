package io.github.blackwellcode.streamvault.data

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Cookie
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** JVM tests for the Twitch browser in [StreamVaultClient] (reading, watchlist, error mapping). */
class TwitchClientTest {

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

    private fun metaHtml(token: String): String =
        """<html><head><meta name="csrf-token" content="$token"></head></html>"""

    // ---- streams -----------------------------------------------------------------------------

    @Test
    fun twitchStreamsBuildsQueryAndParsesItems() = runTest {
        val body = """
            {"items":[
              {"login":"SampleChannel","display_name":"Channel","title":"Title","game_name":"Game","viewer_count":5,
               "thumbnail_url":"http://cdn.example.org/t.jpg"},
              {"login":"a/b","title":"broken"},
              {"login":"","title":"empty"},
              {"login":"samplechannel","title":"duplicate"},
              {"login":"two","thumbnail_url":"https://cdn.example.org/z.jpg"}
            ],"cursor":""}
        """.trimIndent()
        enqueue(200, body)

        val result = client.twitchStreams(gameId = "1", language = "de", after = "abc")

        val page = (result as TwitchResult.Ok<TwitchPage<TwitchStream>>).value
        val request = server.takeRequest()
        assertEquals(
            "/api/app/twitch/streams?game_id=1&language=de&after=abc",
            request.requestLine.substringAfter(' ').substringBefore(' '),
        )
        assertEquals("1", request.headers["X-StreamVault-App"])

        assertEquals(listOf("samplechannel", "two"), page.items.map { it.login })
        val first = page.items[0]
        assertEquals("Channel", first.displayName)
        assertEquals("Title", first.title)
        assertEquals("Game", first.gameName)
        assertEquals(5, first.viewers)
        assertNull(first.thumbnailUrl)
        assertEquals("https://cdn.example.org/z.jpg", page.items[1].thumbnailUrl)
        assertNull(page.cursor)
    }

    @Test
    fun twitchStreamsOmitsNullAndEmptyParameters() = runTest {
        enqueue(200, """{"items":[],"cursor":null}""")

        client.twitchStreams(gameId = null, language = "", after = null)

        assertEquals("/api/app/twitch/streams", requestPath())
    }

    // ---- categories --------------------------------------------------------------------------

    @Test
    fun twitchCategoriesWithQuery() = runTest {
        val body = """{"items":[{"id":"509658","name":"Just Chatting","box_art_url":"https://x/y.jpg"}]}"""
        enqueue(200, body)

        val result = client.twitchCategories(query = "just")

        val page = (result as TwitchResult.Ok<TwitchPage<TwitchCategory>>).value
        assertEquals("/api/app/twitch/categories?q=just", requestPath())
        assertEquals("509658", page.items.single().id)
        assertEquals("Just Chatting", page.items.single().name)
    }

    @Test
    fun twitchCategoriesWithoutQuery() = runTest {
        enqueue(200, """{"items":[],"cursor":"next1"}""")

        val result = client.twitchCategories()

        val page = (result as TwitchResult.Ok<TwitchPage<TwitchCategory>>).value
        assertEquals("/api/app/twitch/categories", requestPath())
        assertEquals("next1", page.cursor)
    }

    // ---- search ------------------------------------------------------------------------------

    @Test
    fun twitchSearchResolvesRelativeAvatarAgainstBase() = runTest {
        val body = """
            {"channels":[{"login":"samplechannel","display_name":"Channel","is_live":true,
              "title":"T","game_name":"G","viewer_count":7,"avatar_url":"/av/k.png"}],
             "categories":[{"id":"1","name":"Kat"}]}
        """.trimIndent()
        enqueue(200, body)

        val result = client.twitchSearch("kan")

        val search = (result as TwitchResult.Ok<TwitchSearch>).value
        assertEquals("/api/app/twitch/search?q=kan", requestPath())
        val channel = search.channels.single()
        assertEquals(server.url("/av/k.png").toString(), channel.avatarUrl)
        assertEquals(7, channel.viewers)
        assertTrue(channel.live)
        assertEquals("Kat", search.categories.single().name)
    }

    // ---- reading pins --------------------------------------------------------------------------

    @Test
    fun twitchPinsKeepsNullViewerCount() = runTest {
        val body = """{"items":[{"login":"samplechannel","viewer_count":null,"is_live":false}]}"""
        enqueue(200, body)

        val result = client.twitchPins()

        val pins = (result as TwitchResult.Ok<List<TwitchChannel>>).value
        assertEquals("/api/app/twitch/pins", requestPath())
        val pin = pins.single()
        assertEquals("samplechannel", pin.login)
        assertNull(pin.viewers)
        assertFalse(pin.live)
    }

    @Test
    fun twitchPinsMarksUnknownStatus() = runTest {
        enqueue(200, """{"items":[{"login":"a","is_live":false}],"status_ok":false}""")
        enqueue(200, """{"items":[{"login":"a","is_live":false}],"status_ok":true}""")

        assertFalse((client.twitchPins() as TwitchResult.Ok).value.single().statusKnown)
        assertTrue((client.twitchPins() as TwitchResult.Ok).value.single().statusKnown)
    }

    // ---- alert switches of the account ------------------------------------------------------

    @Test
    fun twitchAlertsReadsUserAndSwitches() = runTest {
        enqueue(200, """{"ok":true,"user":"user_a","alerts":{"samplechannel":true,"other_channel":false,"Not A Login":true}}""")

        val result = client.twitchAlerts()

        assertEquals("/api/app/twitch/alerts", requestPath())
        assertEquals(TwitchResult.Ok(AccountAlerts("user_a", mapOf("samplechannel" to true, "other_channel" to false))), result)
    }

    @Test
    fun twitchAlertsNamesOldServerAndMissingRight() = runTest {
        enqueue(404, "")
        enqueue(403, """{"ok":false,"error":"forbidden"}""")

        assertEquals(TwitchResult.Failed(TwitchError.NotFound), client.twitchAlerts())
        assertEquals(TwitchResult.Failed(TwitchError.Forbidden), client.twitchAlerts())
    }

    @Test
    fun setTwitchAlertSendsPutWithSwitchAndCsrfHeader() = runTest {
        enqueue(200, metaHtml("tok"))
        enqueue(200, """{"ok":true}""")
        enqueue(200, """{"ok":true}""")

        assertEquals(TwitchResult.Ok(Unit), client.setTwitchAlert("samplechannel", true))
        assertEquals(TwitchResult.Ok(Unit), client.setTwitchAlert("samplechannel", false))

        server.takeRequest()
        val on = server.takeRequest()
        assertEquals("PUT", on.method)
        assertEquals("/api/app/twitch/alerts/samplechannel", on.url.encodedPath)
        assertEquals("1", on.url.queryParameter("on"))
        assertEquals("tok", on.headers["X-CSRFToken"])
        assertEquals("0", server.takeRequest().url.queryParameter("on"))
    }

    // ---- writing pins ----------------------------------------------------------------------

    @Test
    fun setTwitchPinTrueSendsPutWithCsrfHeader() = runTest {
        enqueue(200, metaHtml("tok"))
        enqueue(200, """{"ok":true}""")

        val result = client.setTwitchPin("samplechannel", true)

        assertEquals(TwitchResult.Ok(Unit), result)
        assertEquals("GET", server.takeRequest().method)
        val put = server.takeRequest()
        assertEquals("PUT", put.method)
        assertEquals("/api/app/twitch/pins/samplechannel", put.url.encodedPath)
        assertEquals("tok", put.headers["X-CSRFToken"])
    }

    @Test
    fun setTwitchPinFalseSendsDelete() = runTest {
        enqueue(200, metaHtml("tok"))
        enqueue(200, """{"ok":true}""")

        client.setTwitchPin("samplechannel", false)

        server.takeRequest()
        val delete = server.takeRequest()
        assertEquals("DELETE", delete.method)
        assertEquals("/api/app/twitch/pins/samplechannel", delete.url.encodedPath)
        assertEquals("tok", delete.headers["X-CSRFToken"])
    }

    @Test
    fun setTwitchPinRefreshesTokenOnceAfterHttp403() = runTest {
        enqueue(200, metaHtml("tok1"))
        enqueue(403, """{"ok":false,"error":"http_403"}""")
        enqueue(200, metaHtml("tok2"))
        enqueue(200, """{"ok":true}""")

        val result = client.setTwitchPin("samplechannel", true)

        assertEquals(TwitchResult.Ok(Unit), result)
        assertEquals(4, server.requestCount)
        server.takeRequest()
        assertEquals("tok1", server.takeRequest().headers["X-CSRFToken"])
        server.takeRequest()
        assertEquals("tok2", server.takeRequest().headers["X-CSRFToken"])
    }

    @Test
    fun setTwitchPinTwiceHttp403IsForbidden() = runTest {
        enqueue(200, metaHtml("tok1"))
        enqueue(403, """{"ok":false,"error":"http_403"}""")
        enqueue(200, metaHtml("tok2"))
        enqueue(403, """{"ok":false,"error":"http_403"}""")

        val result = client.setTwitchPin("samplechannel", true)

        assertEquals(TwitchResult.Failed(TwitchError.Forbidden), result)
        assertEquals(4, server.requestCount)
    }

    @Test
    fun setTwitchPinRoleForbiddenIsNotRetried() = runTest {
        enqueue(200, metaHtml("tok"))
        enqueue(403, """{"ok":false,"error":"forbidden"}""")

        val result = client.setTwitchPin("samplechannel", true)

        assertEquals(TwitchResult.Failed(TwitchError.Forbidden), result)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun setTwitchPinRejectsInvalidLogin() {
        assertThrows(IllegalArgumentException::class.java) {
            runTest { client.setTwitchPin("A/..", true) }
        }
    }

    // ---- error mapping ---------------------------------------------------------------------

    @Test
    fun unauthorizedLogsOutAndClearsSession() = runTest {
        seedSessionCookie()
        enqueue(401)
        enqueue(401) // Cross-check

        assertEquals(TwitchResult.Failed(TwitchError.LoggedOut), client.twitchStreams())
        assertFalse(jar.hasSession())
    }

    /** A single 401 proves no sign-out: the cross-check passes and the cookie stays. */
    @Test
    fun unauthorizedKeepsValidSession() = runTest {
        seedSessionCookie()
        enqueue(401)
        enqueue(200, """{"channels":[]}""")

        assertEquals(TwitchResult.Failed(TwitchError.Forbidden), client.twitchStreams())
        assertTrue(jar.hasSession())
    }

    @Test
    fun rateLimitedIsMapped() = runTest {
        enqueue(429)

        assertEquals(TwitchResult.Failed(TwitchError.RateLimited), client.twitchStreams())
    }

    @Test
    fun notConfiguredIsMapped() = runTest {
        enqueue(503, """{"ok":false,"error":"twitch_not_configured"}""")

        assertEquals(TwitchResult.Failed(TwitchError.NotConfigured), client.twitchStreams())
    }

    @Test
    fun unavailableIsMapped() = runTest {
        enqueue(503, """{"ok":false,"error":"twitch_unavailable"}""")

        assertEquals(TwitchResult.Failed(TwitchError.Unavailable), client.twitchStreams())
    }

    @Test
    fun tooManyPinsIsMapped() = runTest {
        enqueue(400, """{"ok":false,"error":"too_many_pins"}""")

        assertEquals(TwitchResult.Failed(TwitchError.TooManyPins), client.twitchStreams())
    }

    @Test
    fun notFoundIsMapped() = runTest {
        enqueue(404)

        assertEquals(TwitchResult.Failed(TwitchError.NotFound), client.twitchStreams())
    }

    @Test
    fun brokenJsonOn200IsUnavailable() = runTest {
        enqueue(200, "broken")

        assertEquals(TwitchResult.Failed(TwitchError.Unavailable), client.twitchStreams())
    }

    @Test
    fun redirectToLoginLogsOut() = runTest {
        seedSessionCookie()
        enqueue(302, "", "Location" to "/login")
        enqueue(302, "", "Location" to "/login") // Cross-check

        assertEquals(TwitchResult.Failed(TwitchError.LoggedOut), client.twitchStreams())
        assertFalse(jar.hasSession())
    }

    @Test
    fun closedServerIsNetworkError() = runTest {
        server.close()
        serverClosed = true

        assertEquals(TwitchResult.Failed(TwitchError.Network), client.twitchStreams())
    }

    // ---- live start and live chat ------------------------------------------------------------

    @Test
    fun liveReadyTooManyLiveIsMapped() = runTest {
        enqueue(429, """{"ok":false,"error":"too_many_live"}""")

        assertEquals(LiveResult.TooManyLive, client.liveReady("samplechannel"))
    }

    @Test
    fun liveReadyRoleForbiddenIsMapped() = runTest {
        enqueue(403, """{"ok":false,"error":"forbidden"}""")

        assertEquals(LiveResult.Forbidden, client.liveReady("samplechannel"))
    }

    @Test
    fun liveReadyRateLimitedIsFailure() = runTest {
        enqueue(429, """{"ok":false,"error":"rate_limited"}""")

        val result = client.liveReady("samplechannel")

        assertTrue(result is LiveResult.Failed)
        assertEquals("HTTP 429", (result as LiveResult.Failed).reason)
    }

    @Test
    fun liveChatRateLimitedIsFailure() = runTest {
        enqueue(429, """{"ok":false,"error":"too_many_live"}""")

        val result = client.liveChat("samplechannel", 0.0)

        assertTrue(result is LiveResult.Failed)
        assertEquals("HTTP 429", (result as LiveResult.Failed).reason)
    }
}
