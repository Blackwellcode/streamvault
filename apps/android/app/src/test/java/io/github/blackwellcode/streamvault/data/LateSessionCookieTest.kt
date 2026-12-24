package io.github.blackwellcode.streamvault.data

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The server renews the session cookie with every response; a late one must not sign anybody in again. */
class LateSessionCookieTest {
    private val server = MockWebServer()
    private val storage = InMemoryCookieStorage()
    private lateinit var jar: SessionCookieJar
    private lateinit var client: StreamVaultClient
    private val arrived = CountDownLatch(1)
    private val answer = CountDownLatch(1)
    @Volatile private var cookieAtTarget: String? = "never requested"

    private fun page(body: String, cookie: String) =
        MockResponse.Builder().code(200).addHeader("Set-Cookie", "session=$cookie; Max-Age=1000; Path=/").body(body).build()

    private fun hold() {
        arrived.countDown()
        answer.await(5, TimeUnit.SECONDS)
    }

    @Before fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/slow" -> {
                    hold()
                    page("", "old-renewed")
                }
                "/redirect" -> {
                    hold()
                    MockResponse.Builder().code(302).addHeader("Location", "/target").build()
                }
                "/target" -> {
                    cookieAtTarget = request.headers["Cookie"]
                    // Like the server: renews only what was sent.
                    if (cookieAtTarget == null) MockResponse.Builder().code(200).build() else page("", "old-renewed")
                }
                "/api/app/channels" -> {
                    hold()
                    MockResponse.Builder().code(401).build()
                }
                "/logout" -> MockResponse.Builder().code(302).addHeader("Location", "/login").build()
                "/login" ->
                    if (request.method == "POST") {
                        MockResponse.Builder().code(302).addHeader("Location", "/")
                            .addHeader("Set-Cookie", "session=new; Max-Age=1000; Path=/").build()
                    } else {
                        page("""<input type="hidden" name="csrf_token" value="t">""", "anonymous")
                    }
                else -> page("""<meta name="csrf-token" content="t">""", "old")
            }
        }
        server.start()
        jar = SessionCookieJar(server.hostName, storage, requireHttps = false)
        client = StreamVaultClient(server.url("/"), jar, logError = { _, _ -> })
        get("/")
        assertTrue(jar.hasSession())
    }

    @After fun tearDown() = server.close()

    private fun get(path: String) = client.http.newCall(Request.Builder().url(server.url(path)).build()).execute().close()

    /** Runs [block] while a request of the old session is still open, then lets that request be answered. */
    private fun whileRequestPending(request: () -> Unit = { get("/slow") }, block: suspend () -> Unit) {
        val late = thread { request() }
        assertTrue(arrived.await(5, TimeUnit.SECONDS))
        runBlocking { block() }
        answer.countDown()
        late.join(5_000)
        assertFalse(late.isAlive)
    }

    @Test fun lateAnswerDoesNotSignInAgainAfterLogout() {
        whileRequestPending { client.logout() }
        assertFalse(jar.hasSession())
        assertNull(storage.load())
    }

    @Test fun redirectAfterLogoutDoesNotCarryTheOldCookie() {
        whileRequestPending({ get("/redirect") }) { client.logout() }
        assertNull(cookieAtTarget)
        assertFalse(jar.hasSession())
    }

    @Test fun redirectInARunningSessionKeepsTheCookie() {
        answer.countDown()
        get("/redirect")
        assertEquals("session=old", cookieAtTarget)
    }

    @Test fun lateAnswerDoesNotReplaceTheCookieOfTheNextLogin() {
        whileRequestPending { assertEquals(LoginResult.Success, client.login("a", "test")) }
        assertEquals("new", jar.loadForRequest(server.url("/")).single().value)
    }

    @Test fun lateRejectionOfTheOldSessionKeepsTheNextLogin() {
        whileRequestPending({ runBlocking { client.channels() } }) {
            assertEquals(LoginResult.Success, client.login("a", "test"))
        }
        assertTrue(jar.hasSession())
    }

    @Test fun rejectionOfTheCurrentSessionStillEndsIt() {
        answer.countDown()
        assertEquals(ApiResult.LoggedOut, runBlocking { client.channels() })
        assertFalse(jar.hasSession())
    }

    /** Away to another server and back: host and port match again, but the session is over. */
    @Test fun lateAnswerAfterChangingTheServerIsIgnored() {
        whileRequestPending {
            jar.useServer(server.url("/").newBuilder().host("other.example.com").build())
            jar.useServer(server.url("/"))
        }
        assertFalse(jar.hasSession())
        assertNull(storage.load())
    }

    @Test fun sameServerAgainKeepsTheSession() {
        jar.useServer(server.url("/"))
        get("/")
        jar.useServer(server.url("/"))
        assertEquals("old", jar.loadForRequest(server.url("/")).single().value)
    }
}
