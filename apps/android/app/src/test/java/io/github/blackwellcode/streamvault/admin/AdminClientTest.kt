package io.github.blackwellcode.streamvault.admin

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class AdminClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: AdminClient
    @Before fun setUp() { server = MockWebServer(); server.start(); client = AdminClient(server.url("/"), OkHttpClient.Builder().followRedirects(false).build()) { _, _ -> } }
    @After fun tearDown() { server.close() }
    private fun enqueue(code: Int, body: String = "", vararg headers: Pair<String, String>) { val b = MockResponse.Builder().code(code); if (body.isNotEmpty()) b.body(body); headers.forEach { b.addHeader(it.first, it.second) }; server.enqueue(b.build()) }
    private fun req() = server.takeRequest()
    private fun ok(v: AdminResult<*>) = assertTrue(v is AdminResult.Ok<*>)
    private fun appHeader() { assertEquals("1", req().headers[AdminClient.APP_HEADER]) }

    @Test fun overviewStoresTokenAndPostReusesItWithoutBootstrap() = runBlocking {
        enqueue(200, """{"csrf_token":"saved"}"""); enqueue(200, """{"ok":true,"msg":"done"}""")
        ok(client.overview()); val get = req(); assertEquals("1", get.headers[AdminClient.APP_HEADER]); assertEquals("/api/app/admin/overview", get.url.encodedPath)
        ok(client.post(listOf("channels", "restart"))); val post = req(); assertEquals("1", post.headers[AdminClient.APP_HEADER]); assertEquals("saved", post.headers["X-CSRFToken"]); assertTrue(post.body!!.utf8().contains("csrf_token=saved")); assertEquals(2, server.requestCount)
    }
    @Test fun postFetchesCsrfBeforePosting() = runBlocking {
        enqueue(200, """{"csrf_token":"fresh"}"""); enqueue(200, """{"ok":true}""")
        ok(client.post(listOf("admin", "ban", "manual"), mapOf("ban_ip" to "127.0.0.1")))
        val get = req(); assertEquals("GET", get.method); assertEquals("/api/app/channels", get.url.encodedPath); assertEquals("1", get.headers[AdminClient.APP_HEADER])
        val post = req(); assertEquals("fresh", post.headers["X-CSRFToken"]); assertTrue(post.body!!.utf8().contains("csrf_token=fresh"))
    }
    @Test fun csrf403RefreshesAndRetriesButTwiceFails() = runBlocking {
        enqueue(200, """{"csrf_token":"a"}"""); enqueue(403, "{}")
        enqueue(200, """{"csrf_token":"b"}"""); enqueue(200, """{"ok":true}""")
        ok(client.post(listOf("channels", "restart"))); req(); assertEquals("a", req().headers["X-CSRFToken"]); assertEquals("1", req().headers[AdminClient.APP_HEADER]); assertEquals("b", req().headers["X-CSRFToken"])
    }
    @Test fun two403sReturnFailed() = runBlocking {
        enqueue(200, """{"csrf_token":"a"}"""); enqueue(403, "{}"); enqueue(200, """{"csrf_token":"b"}"""); enqueue(403, "{}")
        assertTrue(client.post(listOf("x")) is AdminResult.Failed)
    }
    @Test fun forbidden403DoesNotRetry() = runBlocking {
        enqueue(200, """{"csrf_token":"a"}"""); enqueue(403, """{"error":"forbidden"}""")
        assertEquals(AdminResult.Forbidden, client.post(listOf("x"))); assertEquals(2, server.requestCount)
    }
    @Test fun mapsHttpStatuses() { runBlocking {
        enqueue(401, "{}"); assertEquals(AdminResult.LoggedOut, client.overview()); req()
        enqueue(302, "", "Location" to "/login"); assertEquals(AdminResult.NotSupported, client.overview()); req()
        enqueue(404); assertEquals(AdminResult.NotSupported, client.overview()); req()
        enqueue(429); assertTrue(client.overview() is AdminResult.Failed); req()
    } }
    @Test fun encodesPathAndJsonPutIncludesToken() = runBlocking {
        enqueue(200, """{"csrf_token":"t"}"""); enqueue(200, """{"ok":true}""")
        ok(client.json("PUT", listOf("api", "admin", "users", "Name Here"), JSONObject().put("name", "x")))
        req(); val sent = req(); assertEquals("/api/admin/users/Name%20Here", sent.url.encodedPath); assertEquals("t", sent.headers["X-CSRFToken"]); val json = JSONObject(sent.body!!.utf8()); assertEquals("t", json.getString("csrf_token"))
        enqueue(200, """{"ok":true}""")
        ok(client.post(listOf("admin", "ban", "192.0.2.1"))); val ban = req(); assertEquals("/admin/ban/192.0.2.1", ban.url.encodedPath); assertEquals("t", ban.headers["X-CSRFToken"])
    }
    @Test fun dotOrBlankSegmentsAreRejectedWithoutRequest() = runBlocking {
        assertTrue(client.post(listOf("channels", "..", "remove")) is AdminResult.Failed)
        assertTrue(client.post(listOf("channels", ".", "remove")) is AdminResult.Failed)
        assertTrue(client.json("DELETE", listOf("api", "admin", "users", " "), null) is AdminResult.Failed)
        assertEquals(0, server.requestCount)
    }
    @Test(expected = IllegalArgumentException::class) fun jsonRejectsPatch() { runBlocking { client.json("PATCH", listOf("x"), null) } }

    @Test fun logNamesOnlyTheRoute() = runBlocking {
        val log = mutableListOf<String>()
        val c = AdminClient(server.url("/"), OkHttpClient()) { msg, e -> log += "$msg ${e?.message}" }
        enqueue(200, """{"csrf_token":"secret","login_logs":[{"ip":"198.51.100.4" """)
        c.overview()
        enqueue(200, """{"csrf_token":"secret"}""")
        server.enqueue(MockResponse.Builder().code(200).body("gone").onResponseStart(mockwebserver3.SocketEffect.ShutdownConnection).build())
        c.post(listOf("admin", "unban", "203.0.113.7"))
        assertEquals(2, log.size)
        assertTrue(log.toString(), log.none { "secret" in it || "198.51" in it || "203.0" in it })
    }

    @Test fun groupsUsesAdminGroupsRouteAndParsesFields() = runBlocking {
        enqueue(200, """{"groups":[{"id":9,"name":"Friends","description":"Test","member_count":3}]}""")
        val result = client.groups() as AdminResult.Ok
        assertEquals("/api/admin/groups", req().url.encodedPath)
        assertEquals(AdminGroup(9, "Friends", "Test", 3), result.value.single())
    }

    @Test fun imageUploadSendsMultipartRouteFieldsAndCsrf() = runBlocking {
        enqueue(200, """{"csrf_token":"upload-token"}""")
        enqueue(200, """{"ok":true}""")
        ok(client.upload(listOf("streamer", "demo_archive", "banner", "update"), mapOf("action" to "save"), "banner_file", "upload.png", "image/png", byteArrayOf(1, 2, 3)))
        assertEquals("/api/app/channels", req().url.encodedPath)
        val post = req()
        assertEquals("/streamer/demo_archive/banner/update", post.url.encodedPath)
        assertEquals("upload-token", post.headers["X-CSRFToken"])
        val body = post.body!!.utf8()
        assertTrue(body.contains("name=\"csrf_token\""))
        assertTrue(body.contains("upload-token"))
        assertTrue(body.contains("name=\"action\""))
        assertTrue(body.contains("name=\"banner_file\"; filename=\"upload.png\""))
    }
}
