package io.github.blackwellcode.streamvault.desktop.live

import io.github.blackwellcode.streamvault.data.LiveResult
import io.github.blackwellcode.streamvault.data.LiveWatchHistory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Live watch times from the server: fetch them and keep the state. */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveWatchTest {
    private val body = """{"ok":true,"channels":[{"channel":"demo_channel","watched_sec":5400.5}],"items":[]}"""

    @Test fun `fetch distinguishes success, older server, sign-out and broken answer`() = runTest {
        MockWebServer().use { server ->
            server.start()
            val source = LiveWatchSource({ server.url("/") }, OkHttpClient.Builder().followRedirects(false).build())
            fun answer(code: Int, text: String = "", location: String? = null) = server.enqueue(
                MockResponse.Builder().code(code).body(text).apply { location?.let { addHeader("Location", it) } }.build(),
            )
            answer(200, body)
            assertEquals(5400L, (source.fetch() as LiveResult.Ok).value.channelSec("demo_channel"))
            assertEquals("/api/app/live-watch", server.takeRequest().url.encodedPath)
            answer(404)
            assertEquals(LiveResult.NotFound, source.fetch())
            answer(401)
            assertEquals(LiveResult.LoggedOut, source.fetch())
            answer(302, location = "/login?next=/")
            assertEquals(LiveResult.LoggedOut, source.fetch())
            answer(200, "<html>")
            assertTrue(source.fetch() is LiveResult.Failed)
            answer(200, """{"ok":false}""")
            assertTrue(source.fetch() is LiveResult.Failed)
        }
    }

    @Test fun `errors and an older server keep the state`() = runTest {
        var next: LiveResult<LiveWatchHistory> = LiveResult.Ok(LiveWatchHistory.parse(body))
        val model = LiveWatchModel(this) { next }
        model.reload(); runCurrent()
        for (result in listOf(LiveResult.Failed("gone"), LiveResult.NotFound, LiveResult.LoggedOut)) {
            next = result
            model.reload(); runCurrent()
            assertEquals(5400L, model.history.value.channelSec("demo_channel"))
        }
    }

    @Test fun `no running answer arrives after signing out`() = runTest {
        val late = CompletableDeferred<LiveResult<LiveWatchHistory>>()
        val model = LiveWatchModel(this) { late.await() }
        model.reload(); runCurrent()
        model.clear()
        late.complete(LiveResult.Ok(LiveWatchHistory.parse(body))); runCurrent()
        assertEquals(LiveWatchHistory(), model.history.value)
    }
}
