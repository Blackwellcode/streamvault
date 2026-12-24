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

class StreamVaultClientTest {

    private lateinit var server: MockWebServer
    private lateinit var jar: SessionCookieJar
    private lateinit var client: StreamVaultClient
    private var serverClosed = false

    private val loginHtml =
        """<html><body><form><input type="hidden" name="csrf_token" value="abc123">""" +
            """<input name="username"></form></body></html>"""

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

    @Test
    fun loginSuccess() = runTest {
        enqueue(200, loginHtml, "Set-Cookie" to "session=pre; Max-Age=1000; Path=/")
        enqueue(
            302,
            "",
            "Location" to "/",
            "Set-Cookie" to "session=post; Max-Age=1000; Path=/",
        )

        val result = client.login("alice", "secret")

        assertEquals(LoginResult.Success, result)
        val get = server.takeRequest()
        assertEquals("/login", get.requestLine.substringAfter(' ').substringBefore(' '))
        val post = server.takeRequest()
        assertEquals("POST", post.method)
        val postBody = post.body?.utf8() ?: ""
        assertTrue(postBody.contains("csrf_token=abc123"))
        assertTrue(postBody.contains("username=alice"))
    }

    @Test
    fun loginWrongPassword() = runTest {
        enqueue(200, loginHtml)
        enqueue(200, loginHtml.replace("<form", "<p>Sign-in failed.</p><form"))

        assertEquals(LoginResult.WrongCredentials, client.login("alice", "wrong"))
    }

    @Test
    fun loginThrottledAfterTooManyAttempts() = runTest {
        enqueue(429, "<html>Too many sign-in attempts.</html>", "Retry-After" to "1800")

        assertEquals(LoginResult.RateLimited, client.login("alice", "secret"))
    }

    @Test
    fun loginRequiresTerms() = runTest {
        enqueue(200, loginHtml)
        enqueue(302, "", "Location" to "/terms")

        assertEquals(LoginResult.TermsRequired, client.login("alice", "secret"))
    }

    @Test
    fun recentVodsOk() = runTest {
        enqueue(200, """{"vods":[],"page":1,"total_pages":1,"total_count":0}""")

        val result = client.recentVods(1)

        assertTrue(result is ApiResult.Ok<*>)
        val page = (result as ApiResult.Ok<VodPage>).value
        assertEquals(0, page.vods.size)
    }

    @Test
    fun recentVodsRedirectLogsOutAndClearsJar() = runTest {
        val seed = Cookie.Builder()
            .name(SessionCookieJar.SESSION_COOKIE)
            .value("seed")
            .hostOnlyDomain(server.hostName)
            .path("/")
            .expiresAt(System.currentTimeMillis() + 60_000L)
            .build()
        jar.saveFromResponse(server.url("/"), listOf(seed))
        assertTrue(jar.hasSession())

        enqueue(302, "", "Location" to "/login?next=/api/dashboard/recent_vods")
        enqueue(401) // Cross-check: session really expired

        val result = client.recentVods(1)

        assertEquals(ApiResult.LoggedOut, result)
        assertFalse(jar.hasSession())
        assertTrue(jar.loadForRequest(server.url("/")).isEmpty())
    }

    @Test
    fun recentVods401WithValidSessionIsForbiddenAndKeepsJar() = runTest {
        val seed = Cookie.Builder()
            .name(SessionCookieJar.SESSION_COOKIE)
            .value("abc")
            .hostOnlyDomain(server.hostName)
            .path("/")
            .expiresAt(System.currentTimeMillis() + 60_000L)
            .build()
        jar.saveFromResponse(server.url("/"), listOf(seed))
        enqueue(401)
        enqueue(200, """{"channels":[]}""")

        assertEquals(ApiResult.Forbidden, client.recentVods(1))
        assertTrue(jar.hasSession())
    }

    @Test
    fun recentVodsTermsError() = runTest {
        enqueue(400, """{"ok":false,"error":"terms_acceptance_required"}""")

        assertEquals(ApiResult.TermsRequired, client.recentVods(1))
    }

    @Test
    fun recentVodsNotFound() = runTest {
        enqueue(404)

        assertEquals(ApiResult.NotFound, client.recentVods(1))
    }

    @Test
    fun recentVodsRateLimited() = runTest {
        enqueue(429)

        assertEquals(ApiResult.RateLimited, client.recentVods(1))
    }

    @Test
    fun recentVodsInvalidJsonIsServerError200() = runTest {
        enqueue(200, "broken")

        assertEquals(ApiResult.ServerError(200), client.recentVods(1))
    }

    @Test
    fun channelVodsEncodesChannelAndQuery() = runTest {
        enqueue(200, """{"vods":[]}""")

        val result = client.channelVods("a b", 2)

        assertTrue(result is ApiResult.Ok<*>)
        val request = server.takeRequest()
        assertEquals(
            "/api/app/channels/a%20b/vods?page=2&sort=new",
            request.requestLine.substringAfter(' ').substringBefore(' '),
        )
    }

    @Test
    fun connectionClosedIsNetworkError() = runTest {
        val closedClient = StreamVaultClient(
            baseUrl = server.url("/"),
            cookieJar = SessionCookieJar(
                server.hostName,
                InMemoryCookieStorage(),
                requireHttps = false,
            ),
            logError = { _, _ -> },
        )
        server.close()
        serverClosed = true

        val result = closedClient.recentVods(1)

        assertTrue(result is ApiResult.NetworkError)
    }
}
