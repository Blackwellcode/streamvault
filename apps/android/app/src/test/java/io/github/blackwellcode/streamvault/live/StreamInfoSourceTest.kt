package io.github.blackwellcode.streamvault.live

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.After
import org.junit.Test
import io.github.blackwellcode.streamvault.data.LiveResult
import java.time.Instant
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class StreamInfoSourceTest {

    private lateinit var server: MockWebServer
    private lateinit var source: StreamInfoSource

    private val expected = StreamInfo(
        title = "T",
        game = "G",
        viewers = 1234,
        startedAt = Instant.parse("2026-12-08T09:00:00Z"),
        live = true,
        recording = true,
    )

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        source = StreamInfoSource(server.url("/"), OkHttpClient.Builder().followRedirects(false).build()) { _, _ -> }
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun ok(body: String) = MockResponse.Builder()
        .code(200)
        .addHeader("Content-Type", "application/json")
        .body(body)
        .build()

    private fun redirect(location: String) = MockResponse.Builder()
        .code(302)
        .addHeader("Location", location)
        .build()

    private fun lastRequest(): RecordedRequest = server.takeRequest(5, TimeUnit.SECONDS) ?: error("no request received")

    @Test
    fun okResponseDeliversParsedValues() = runTest {
        server.enqueue(ok("""{"ok":true,"stream":{"title":"T","game_name":"G","viewer_count":1234,
            "started_at":"2026-12-08T09:00:00Z","is_live":true,"recording":true}}"""))

        val result = source.fetch("demo")

        assertEquals(LiveResult.Ok(expected), result)
        val request = lastRequest()
        assertEquals("/api/twitch/stream/demo", request.url.encodedPath)
        assertEquals("application/json", request.headers["Accept"])
    }

    @Test
    fun loginWithSpecialCharactersIsOneEncodedSegment() = runTest {
        server.enqueue(ok("""{"ok":true,"stream":{}}"""))
        source.fetch("my channel/x")
        assertEquals("/api/twitch/stream/my%20channel%2Fx", lastRequest().url.encodedPath)
    }

    @Test
    fun redirectToLoginMeansLoggedOut() = runTest {
        server.enqueue(redirect("/login?next=x"))
        assertEquals(LiveResult.LoggedOut, source.fetch("demo"))
    }

    @Test
    fun asksTheCurrentServerOnEveryCall() = runTest {
        val other = MockWebServer().apply { start() }
        try {
            var base = server.url("/")
            val switching = StreamInfoSource({ base }, OkHttpClient()) { _, _ -> }
            server.enqueue(ok("""{"ok":true,"stream":{}}"""))
            other.enqueue(ok("""{"ok":true,"stream":{}}"""))
            switching.fetch("demo")
            base = other.url("/")
            switching.fetch("demo")
            assertEquals(1, server.requestCount)
            assertEquals(1, other.requestCount)
        } finally {
            other.close()
        }
    }

    @Test
    fun redirectElsewhereMeansFailed() = runTest {
        server.enqueue(redirect("/elsewhere"))
        assertTrue(source.fetch("demo") is LiveResult.Failed)
    }

    @Test
    fun unauthorizedMeansLoggedOut() = runTest {
        server.enqueue(MockResponse.Builder().code(401).build())
        assertEquals(LiveResult.LoggedOut, source.fetch("demo"))
    }

    @Test
    fun notFoundMeansNotFound() = runTest {
        server.enqueue(MockResponse.Builder().code(404).build())
        assertEquals(LiveResult.NotFound, source.fetch("demo"))
    }

    @Test
    fun serverErrorMeansFailed() = runTest {
        server.enqueue(MockResponse.Builder().code(500).build())
        assertTrue(source.fetch("demo") is LiveResult.Failed)
    }

    @Test
    fun invalidJsonMeansFailed() = runTest {
        server.enqueue(ok("broken"))
        assertTrue(source.fetch("demo") is LiveResult.Failed)
    }
}
