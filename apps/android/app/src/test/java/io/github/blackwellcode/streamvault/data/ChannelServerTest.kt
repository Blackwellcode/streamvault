package io.github.blackwellcode.streamvault.data

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Cookie
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Recording via [StreamVaultClient]: permissions, CSRF, error mapping. Never runs against the real server. */
class ChannelServerTest {
    private lateinit var server: MockWebServer
    private lateinit var jar: SessionCookieJar
    private lateinit var client: StreamVaultClient

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        jar = SessionCookieJar(server.hostName, InMemoryCookieStorage(), requireHttps = false)
        client = StreamVaultClient(baseUrl = server.url("/"), cookieJar = jar, logError = { _, _ -> })
        val seed = Cookie.Builder().name(SessionCookieJar.SESSION_COOKIE).value("seed").hostOnlyDomain(server.hostName)
            .path("/").expiresAt(System.currentTimeMillis() + 60_000L).build()
        jar.saveFromResponse(server.url("/"), listOf(seed))
    }

    @After
    fun tearDown() = server.close()

    private fun enqueue(code: Int, body: String = "") = server.enqueue(MockResponse.Builder().code(code).body(body).build())
    private fun enqueueToken(token: String) = enqueue(200, """<html><head><meta name="csrf-token" content="$token"></head></html>""")

    @Test
    fun sourcesReadFlagsAndSkipYoutube() = runTest {
        enqueue(
            200,
            """{"ok":true,"failed":[],"channels":{"archives":[{"sources":[
                {"name":"Anna","platform":"twitch","record":1},
                {"name":"bert","platform":"twitch","record":false},
                {"name":"no.login","platform":"twitch","record":1},
                {"name":"anna_youtube","platform":"youtube","record":1}]}]}}""",
        )
        assertEquals(
            ServerResult.Ok(mapOf("anna" to SourceFlags(true), "bert" to SourceFlags(false))),
            client.sources(),
        )
        val request = server.takeRequest()
        assertEquals("/api/app/admin/overview", request.url.encodedPath)
        assertEquals("1", request.headers["X-StreamVault-App"])
    }

    @Test
    fun incompleteOverviewIsNotAnEmptyList() = runTest {
        enqueue(200, """{"ok":true,"failed":["channels"],"channels":{"archives":[]}}""")
        assertTrue(client.sources() is ServerResult.Failed)
        enqueue(200, """{"ok":true,"channels":{"archives":[]}}""")
        assertTrue(client.sources() is ServerResult.Failed)
    }

    @Test
    fun newServerWithoutChannelsIsAnEmptyList() = runTest {
        enqueue(200, """{"ok":true,"failed":[],"channels":{"archives":[]}}""")
        assertEquals(ServerResult.Ok(emptyMap<String, SourceFlags>()), client.sources())
    }

    @Test
    fun setRecordSendsFormWithToken() = runTest {
        enqueueToken("tok")
        enqueue(200, """{"ok":true,"msg":"","error":null}""")
        assertEquals(ServerResult.Ok(Unit), client.setRecord("anna", true))
        server.takeRequest()
        val post = server.takeRequest()
        assertEquals("POST", post.method)
        assertEquals("/channels/source_record/anna", post.url.encodedPath)
        assertEquals("tok", post.headers["X-CSRFToken"])
        assertEquals("csrf_token=tok&enabled=1", post.body?.utf8())
    }

    @Test
    fun addUsesItsRoute() = runTest {
        enqueueToken("tok")
        repeat(2) { enqueue(200, """{"ok":true}""") }
        client.addSource("bert", record = true)
        client.addSource("carl", record = false)
        server.takeRequest()
        val record = server.takeRequest()
        assertEquals("/channels/add", record.url.encodedPath)
        assertTrue(record.body!!.utf8().endsWith("channel=bert&archive_name=&mode=record"))
        assertTrue(server.takeRequest().body!!.utf8().endsWith("channel=carl&archive_name=&mode=live_only"))
    }

    @Test
    fun expiredTokenIsRenewedOnce() = runTest {
        enqueueToken("old")
        enqueue(403, """{"ok":false,"error":"csrf"}""")
        enqueueToken("new")
        enqueue(200, """{"ok":true}""")
        assertEquals(ServerResult.Ok(Unit), client.setRecord("anna", false))
        assertEquals(4, server.requestCount)
    }

    @Test
    fun missingRoleIsForbiddenWithoutSecondAttempt() = runTest {
        enqueueToken("tok")
        enqueue(403, """{"ok":false,"error":"forbidden"}""")
        assertEquals(ServerResult.Forbidden, client.setRecord("anna", true))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun refusalAndHtmlAreNotSuccess() = runTest {
        enqueueToken("tok")
        enqueue(200, """{"ok":false,"error":"Unknown channel"}""")
        assertEquals(ServerResult.Failed("Unknown channel"), client.setRecord("anna", true))
        enqueue(200, "<html>Page</html>")
        assertTrue(client.setRecord("anna", true) is ServerResult.Failed)
    }

    @Test
    fun loginRequiredKeepsCookieAndUnknownRouteIsNotSupported() = runTest {
        enqueue(401, """{"ok":false,"error":"login_required"}""")
        assertEquals(ServerResult.LoggedOut, client.sources())
        assertTrue(jar.hasSession())
        enqueue(404, """{"ok":false,"error":"http_404"}""")
        assertEquals(ServerResult.NotSupported, client.sources())
    }

    @Test
    fun invalidLoginNeverReachesTheServer() {
        assertThrows(IllegalArgumentException::class.java) { runTest { client.setRecord("../admin", true) } }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun backgroundPinsUseAppMode() = runTest {
        enqueue(200, """{"items":[]}""")
        assertEquals(ApiResult.Ok(emptyList<TwitchChannel>()), client.pinsKeepingSession())
        assertEquals("1", server.takeRequest().headers["X-StreamVault-App"])
    }

    @Test
    fun backgroundCheckKeepsSessionOnLogout() = runTest {
        enqueue(401, """{"error":"login_required"}""")
        assertEquals(ApiResult.LoggedOut, client.channelsKeepingSession())
        assertTrue(jar.hasSession())
    }

    @Test
    fun alertsReadOnlyValidSwitches() = runTest {
        enqueue(200, """{"ok":true,"user":"pia","alerts":{"anna":true,"bert":false,"no.login":true,"carl":"yes"}}""")
        assertEquals(ApiResult.Ok(AccountAlerts("pia", mapOf("anna" to true, "bert" to false))), client.alertsKeepingSession())
        assertEquals("/api/app/twitch/alerts", server.takeRequest().url.encodedPath)
        enqueue(404, "")
        assertEquals(ApiResult.NotFound, client.alertsKeepingSession())
    }

    @Test
    fun setAlertSendsPutWithToken() = runTest {
        enqueueToken("tok")
        enqueue(200, """{"ok":true,"login":"anna","on":false}""")
        assertEquals(TwitchResult.Ok(Unit), client.setAlert("anna", false))
        server.takeRequest()
        val put = server.takeRequest()
        assertEquals("PUT", put.method)
        assertEquals("/api/app/twitch/alerts/anna", put.url.encodedPath)
        assertEquals("0", put.url.queryParameter("on"))
        assertEquals("tok", put.headers["X-CSRFToken"])
    }

    @Test
    fun setAlertInBackgroundNeverSignsOut() = runTest {
        enqueueToken("tok")
        enqueue(401, """{"ok":false}""")
        assertEquals(TwitchResult.Failed(TwitchError.LoggedOut), client.setAlert("anna", true))
        assertTrue(jar.loadForRequest(server.url("/")).isNotEmpty())
    }

    @Test
    fun avatarIsTakenFromExactSearchHit() = runTest {
        enqueue(200, """{"ok":true,"channels":[{"login":"anna2","display_name":"Anna2","avatar_url":"/a2.png"},{"login":"anna","display_name":"Anna","avatar_url":"/a.png"}],"categories":[]}""")
        assertEquals(ApiResult.Ok(server.url("/a.png").toString()), client.avatarKeepingSession("anna"))
    }
}
