package io.github.blackwellcode.streamvault.data

import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Cookie
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class StreamVaultClientClipTest {
    private lateinit var server: MockWebServer
    private lateinit var jar: SessionCookieJar
    private lateinit var client: StreamVaultClient
    private val csrfPage = "<html><meta name=\"csrf-token\" content=\"token1\"></html>"

    @Before fun setUp() {
        server = MockWebServer()
        server.start()
        jar = SessionCookieJar(server.hostName, InMemoryCookieStorage(), requireHttps = false)
        client = StreamVaultClient(server.url("/"), jar, logError = { _, _ -> })
    }

    @After fun tearDown() { server.close() }

    @Test fun startLiveClipPostsExpectedFieldsAndCsrf() = runBlocking {
        server.enqueue(MockResponse.Builder().code(200).body(csrfPage).build())
        server.enqueue(MockResponse.Builder().code(200).body(readyJob).build())
        val result = client.startClip("channel", null, null)
        assertTrue(result is ClipResult.Ok)
        val page = server.takeRequest()
        assertEquals("/", path(page))
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/clip/instant/channel", path(request))
        assertEquals("token1", request.headers["X-CSRFToken"])
        val body = request.body?.utf8().orEmpty()
        assertTrue(body.contains("source=live"))
        assertTrue(body.contains("csrf_token=token1"))
    }

    @Test fun startLiveClipSendsViewerLagCappedAtSixtySeconds() = runBlocking {
        server.enqueue(MockResponse.Builder().code(200).body(csrfPage).build())
        server.enqueue(MockResponse.Builder().code(200).body(readyJob).build())
        server.enqueue(MockResponse.Builder().code(200).body(readyJob).build())
        server.enqueue(MockResponse.Builder().code(200).body(readyJob).build())
        assertTrue(client.startClip("channel", null, null, 6.789) is ClipResult.Ok)
        server.takeRequest()
        assertTrue(server.takeRequest().body?.utf8().orEmpty().contains("behind=6.79"))
        assertTrue(client.startClip("channel", null, null, 500.0) is ClipResult.Ok)
        assertTrue(server.takeRequest().body?.utf8().orEmpty().contains("behind=60.00"))
        assertTrue(client.startClip("channel", null, null, Double.NaN) is ClipResult.Ok)
        assertFalse(server.takeRequest().body?.utf8().orEmpty().contains("behind="))
    }

    @Test fun startVodClipPostsFilenamePositionAndSource() = runBlocking {
        server.enqueue(MockResponse.Builder().code(200).body(csrfPage).build())
        server.enqueue(MockResponse.Builder().code(200).body(readyJob).build())
        assertTrue(client.startClip("channel", "vod.mp4", 12.345) is ClipResult.Ok)
        server.takeRequest()
        val request = server.takeRequest()
        val body = request.body?.utf8().orEmpty()
        assertTrue(body.contains("source=vod"))
        assertTrue(body.contains("filename=vod.mp4"))
        assertTrue(body.contains("position=12.35"))
        assertEquals("token1", request.headers["X-CSRFToken"])
    }

    @Test fun forbiddenRefreshesCsrfAndRetriesOnce() = runBlocking {
        server.enqueue(MockResponse.Builder().code(200).body(csrfPage).build())
        server.enqueue(MockResponse.Builder().code(403).build())
        server.enqueue(MockResponse.Builder().code(200).body(csrfPage.replace("token1", "token2")).build())
        server.enqueue(MockResponse.Builder().code(200).body(readyJob).build())
        assertTrue(client.startClip("channel", null, null) is ClipResult.Ok)
        server.takeRequest()
        assertEquals("token1", server.takeRequest().headers["X-CSRFToken"])
        server.takeRequest()
        assertEquals("token2", server.takeRequest().headers["X-CSRFToken"])
    }

    @Test fun redirectToLoginReturnsLoggedOut() = runBlocking {
        server.enqueue(MockResponse.Builder().code(200).body(csrfPage).build())
        server.enqueue(MockResponse.Builder().code(302).addHeader("Location", "/login").build())
        assertEquals(ClipResult.LoggedOut, client.startClip("channel", null, null))
    }

    @Test fun tooManyRequestsReturnsFailed() = runBlocking {
        server.enqueue(MockResponse.Builder().code(200).body(csrfPage).build())
        server.enqueue(MockResponse.Builder().code(429).build())
        val result = client.startClip("channel", null, null)
        assertTrue(result is ClipResult.Failed)
    }

    @Test fun mediaUrlAcceptsOnlySafeRelativePaths() {
        assertEquals(null, client.clipMediaUrl("//evil"))
        assertEquals(null, client.clipMediaUrl("https://other-domain/x"))
        assertEquals(null, client.clipMediaUrl("clip/media/a.mp4"))
        assertEquals(server.url("/clip/media/a/b.mp4"), client.clipMediaUrl("/clip/media/a/b.mp4"))
    }

    @Test fun downloadClipCopiesBodyAndRequiresHttp200() = runBlocking {
        server.enqueue(MockResponse.Builder().code(200).body("clip-bytes").build())
        val sink = ByteArrayOutputStream()
        assertEquals(10L, client.downloadClip("/clip/media/a/b.mp4", sink))
        assertEquals("clip-bytes", sink.toString("UTF-8"))
        server.enqueue(MockResponse.Builder().code(206).body("partial").build())
        try {
            client.downloadClip("/clip/media/a/b.mp4", ByteArrayOutputStream())
            throw AssertionError("HTTP 206 must be rejected")
        } catch (_: java.io.IOException) { }
    }

    @Test fun downloadClipTreatsUnauthorizedResponseAsLoggedOut() = runBlocking {
        server.enqueue(MockResponse.Builder().code(401).build())
        try {
            client.downloadClip("/clip/media/a/b.mp4", ByteArrayOutputStream())
            throw AssertionError("HTTP 401 must be rejected as signed out")
        } catch (e: java.io.IOException) {
            assertEquals("Signed out, please sign in again", e.message)
        }
    }

    @Test fun trimClipPostsStartAndEnd() = runBlocking {
        server.enqueue(MockResponse.Builder().code(200).body(csrfPage).build())
        server.enqueue(MockResponse.Builder().code(200).body(readyJob).build())
        assertTrue(client.trimClip("channel", "clip.mp4", 1.234, 5.678) is ClipResult.Ok)
        server.takeRequest()
        val request = server.takeRequest()
        assertEquals("/clip/trim/channel/clip.mp4", path(request))
        assertTrue(request.body?.utf8().orEmpty().contains("start=1.23"))
        assertTrue(request.body?.utf8().orEmpty().contains("end=5.68"))
    }

    @Test fun clipJobParsesStatus() = runBlocking {
        server.enqueue(MockResponse.Builder().code(200).body(readyJob).build())
        val result = client.clipJob("job-1")
        assertTrue(result is ClipResult.Ok)
        assertEquals(ClipStatus.DONE, (result as ClipResult.Ok).job.status)
    }

    private fun path(request: mockwebserver3.RecordedRequest) =
        request.requestLine.substringAfter(' ').substringBefore(' ')

    private val readyJob = """{"id":"job-1","status":"done","streamer":"channel","clip_filename":"a.mp4","media_url":"/clip/media/a.mp4"}"""
}
