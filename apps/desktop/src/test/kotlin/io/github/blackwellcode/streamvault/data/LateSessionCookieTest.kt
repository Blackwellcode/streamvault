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

/** The server renews the session cookie with every answer; a late one must not sign anyone in again. */
class LateSessionCookieTest {
    private val server = MockWebServer()
    private val storage = InMemoryCookieStorage()
    private lateinit var jar: SessionCookieJar
    private lateinit var client: StreamVaultClient
    private val arrived = CountDownLatch(1)
    private val answer = CountDownLatch(1)
    private val foreign = MockWebServer()
    private var redirectTo = "/target"
    @Volatile private var cookieAtTarget: String? = "never requested"

    private fun page(body: String, cookie: String) =
        MockResponse.Builder().code(200).addHeader("Set-Cookie", "session=$cookie; Max-Age=1000; Path=/").body(body).build()

    @Before fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/slow" -> {
                    arrived.countDown()
                    answer.await(5, TimeUnit.SECONDS)
                    page("", "old-renewed")
                }
                "/redirect" -> {
                    arrived.countDown()
                    answer.await(5, TimeUnit.SECONDS)
                    MockResponse.Builder().code(302).addHeader("Location", redirectTo).build()
                }
                "/target" -> {
                    cookieAtTarget = request.headers["Cookie"]
                    // Like the server: only renews what was sent along.
                    if (cookieAtTarget == null) MockResponse.Builder().code(200).build() else page("", "old-renewed")
                }
                "/api/app/channels" -> {
                    arrived.countDown()
                    answer.await(5, TimeUnit.SECONDS)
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
        open("/")
        assertTrue(jar.hasSession())
    }

    @After fun tearDown() {
        server.close()
        foreign.close()
    }

    private fun open(path: String) = client.http.newCall(Request.Builder().url(server.url(path)).build()).execute().close()

    /** Runs [block] while a request of the old session is still open, and lets it answer afterwards. */
    private fun whileRequestPending(request: () -> Unit = { open("/slow") }, block: suspend () -> Unit) {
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

    @Test fun redirectAfterLogoutDoesNotCarryOldCookie() {
        whileRequestPending({ open("/redirect") }) { client.logout() }
        assertNull(cookieAtTarget)
        assertFalse(jar.hasSession())
    }

    @Test fun redirectOnSameHostKeepsCookie() {
        answer.countDown()
        open("/redirect")
        assertEquals("session=old", cookieAtTarget)
    }

    @Test fun redirectToForeignHostDoesNotCarryCookie() {
        foreign.enqueue(MockResponse.Builder().code(200).build())
        foreign.start()
        // Same machine, different host name: the jar distinguishes by host.
        redirectTo = foreign.url("/").newBuilder().host(if (server.hostName == "127.0.0.1") "localhost" else "127.0.0.1").build().toString()
        answer.countDown()
        open("/redirect")
        assertNull(foreign.takeRequest(5, TimeUnit.SECONDS)!!.headers["Cookie"])
    }

    @Test fun lateRejectionOfOldSessionKeepsNextLogin() {
        var expired: Boolean? = null
        whileRequestPending({ expired = runBlocking { client.sessionExpired() } }) {
            assertEquals(LoginResult.Success, client.login("a", "test"))
        }
        assertEquals(false, expired)
        assertTrue(jar.hasSession())
    }

    @Test fun lateAnswerDoesNotReplaceCookieOfNextLogin() {
        whileRequestPending { assertEquals(LoginResult.Success, client.login("a", "test")) }
        assertEquals("new", jar.loadForRequest(server.url("/")).single().value)
    }

    @Test fun lateAnswerOfOldServerIsIgnoredAfterServerSwitch() {
        foreign.start()
        whileRequestPending { client.useServer(foreign.url("/")) }
        assertFalse(jar.hasSession())
        assertNull(storage.load())
    }

    @Test fun lateAnswerIsIgnoredAfterSwitchingThereAndBack() {
        foreign.start()
        whileRequestPending {
            client.useServer(foreign.url("/"))
            client.useServer(server.url("/"))
        }
        assertFalse(jar.hasSession())
        assertNull(storage.load())
    }
}
