package io.github.blackwellcode.streamvault.admin

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

class AdminClientUploadTest {
    private lateinit var server: MockWebServer
    private lateinit var client: AdminClient

    @get:Rule val temporaryFolder = TemporaryFolder()

    @Before fun setUp() {
        server = MockWebServer()
        server.start()
        client = AdminClient(server.url("/"), OkHttpClient.Builder().followRedirects(false).build()) { _, _ -> }
    }

    @After fun tearDown() { server.close() }

    private fun enqueue(code: Int, body: String = "", vararg headers: Pair<String, String>) {
        val response = MockResponse.Builder().code(code)
        if (body.isNotEmpty()) response.body(body)
        headers.forEach { response.addHeader(it.first, it.second) }
        server.enqueue(response.build())
    }

    private fun req() = server.takeRequest(5, TimeUnit.SECONDS)!!

    private fun enqueueCsrf() = enqueue(200, """{"csrf_token":"cached-token"}""")

    @Test fun postXhrAddsRequestedWithHeader() = runBlocking {
        enqueueCsrf()
        enqueue(200, """{"success":true,"message":"renamed"}""")

        val result = client.post(listOf("vod", "rename"), xhr = true)

        val bootstrap = req()
        assertEquals("GET", bootstrap.method)
        assertEquals("/api/app/channels", bootstrap.url.encodedPath)
        val post = req()
        assertEquals("POST", post.method)
        assertEquals("XMLHttpRequest", post.headers["X-Requested-With"])
        assertTrue(result is AdminResult.Ok)
        val outcome = (result as AdminResult.Ok).value
        assertTrue(outcome.ok)
        assertEquals("renamed", outcome.message)
    }

    @Test fun postWithoutXhrOmitsRequestedWithHeader() = runBlocking {
        enqueueCsrf()
        enqueue(200, """{"success":true}""")

        val result = client.post(listOf("vod", "delete"))

        req()
        val post = req()
        assertNull(post.headers["X-Requested-With"])
        assertTrue(result is AdminResult.Ok)
    }

    @Test fun postAcceptsActionReplyOnBadRequest() = runBlocking {
        enqueueCsrf()
        enqueue(400, """{"success":false,"message":"Invalid name"}""", "Content-Type" to "application/json")

        val result = client.post(listOf("vod", "rename"), xhr = true)

        req()
        req()
        assertTrue(result is AdminResult.Ok)
        val outcome = (result as AdminResult.Ok).value
        assertFalse(outcome.ok)
        assertEquals("Invalid name", outcome.message)
    }

    @Test fun postMapsGenericBadRequestToFailed() = runBlocking {
        enqueueCsrf()
        enqueue(400, """{"ok":false,"error":"http_400"}""")

        val result = client.post(listOf("admin", "action"))

        req()
        req()
        assertTrue(result is AdminResult.Failed)
    }

    @Test fun uploadSendsMultipartFileAndEncodedPath() = runBlocking {
        enqueueCsrf()
        enqueue(200, """{"success":true}""")
        val file = temporaryFolder.newFile("banner.png").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }

        val result = client.upload(
            listOf("streamer", "a b", "banner", "update"),
            mapOf("action" to "update"),
            "banner_file",
            file,
        )

        req()
        val post = req()
        assertEquals("POST", post.method)
        assertEquals("/streamer/a%20b/banner/update", post.url.encodedPath)
        assertTrue(post.headers["Content-Type"].orEmpty().startsWith("multipart/form-data"))
        assertEquals("cached-token", post.headers["X-CSRFToken"])
        val body = post.body!!.utf8()
        assertTrue(body.contains("name=\"csrf_token\""))
        assertTrue(body.contains("name=\"action\""))
        assertTrue(body.contains("name=\"banner_file\""))
        assertTrue(body.contains("filename=\"banner.png\""))
        assertTrue(body.contains("Content-Type: image/png"))
        assertTrue(body.contains("\u0001\u0002\u0003\u0004"))
        assertTrue(result is AdminResult.Ok)
    }

    @Test fun uploadMissingFileFailsWithoutRequest() = runBlocking {
        val missing = File(temporaryFolder.root, "missing.png")

        val result = client.upload(listOf("streamer", "banner"), emptyMap(), "banner_file", missing)

        assertTrue(result is AdminResult.Failed)
        assertEquals(0, server.requestCount)
    }

    @Test fun uploadRejectsDotDotSegmentWithoutRequest() = runBlocking {
        val file = temporaryFolder.newFile("banner.png")

        val result = client.upload(listOf("streamer", "..", "banner"), emptyMap(), "banner_file", file)

        assertTrue(result is AdminResult.Failed)
        assertEquals(0, server.requestCount)
    }

    @Test fun mimeTypeMapsKnownAndUnknownExtensions() {
        assertEquals("image/jpeg", AdminClient.mimeType("x.JPG").toString())
        assertEquals("application/octet-stream", AdminClient.mimeType("x.bin").toString())
    }

    @Test fun actionReplyParsingAndOutcome() {
        assertTrue(AdminParsing.isActionReply("""{"success":false}"""))
        assertTrue(AdminParsing.isActionReply("""{"error":"name_taken"}"""))
        assertFalse(AdminParsing.isActionReply("""{"error":"http_400"}"""))
        assertFalse(AdminParsing.isActionReply("no json"))
        val outcome = AdminParsing.outcome(true, """{"success":false,"message":"x"}""")
        assertFalse(outcome.ok)
        assertEquals("x", outcome.message)
    }
}
