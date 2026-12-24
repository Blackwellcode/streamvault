package io.github.blackwellcode.streamvault.data

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Common evaluation of the live endpoints and cancellation of running calls. */
class LiveResponsesTest {
    private val server = MockWebServer().apply { start() }
    private val http = OkHttpClient.Builder().followRedirects(false).build()

    @After fun tearDown() = server.close()

    private fun result(code: Int, body: String = "", location: String? = null, refusals: Boolean = false): LiveResult<Int> {
        val answer = MockResponse.Builder().code(code).body(body)
        location?.let { answer.addHeader("Location", it) }
        server.enqueue(answer.build())
        return http.newCall(Request.Builder().url(server.url("/api/live")).build()).execute().use { r -> r.toLiveResult(refusals) { it.toInt() } }
    }

    @Test fun answersAreMappedByStatus() {
        assertEquals(LiveResult.Ok(7), result(200, "7"))
        assertEquals(LiveResult.LoggedOut, result(401))
        assertEquals(LiveResult.NotFound, result(404))
        assertEquals(LiveResult.Failed("HTTP 500"), result(500))
    }

    @Test fun refusalsAreToldApart() {
        assertEquals(LiveResult.TooManyLive, result(429, """{"error":"too_many_live"}""", refusals = true))
        assertEquals(LiveResult.Forbidden, result(403, """{"error":"forbidden"}""", refusals = true))
        assertTrue(result(429, """{"error":"rate_limited"}""", refusals = true) is LiveResult.Failed)
        assertTrue(result(429, "<html>", refusals = true) is LiveResult.Failed)
    }

    @Test fun onlyRedirectToLoginCountsAsSignedOut() {
        assertEquals(LiveResult.LoggedOut, result(302, location = "/login?next=/api/live"))
        assertEquals(LiveResult.LoggedOut, result(302, location = server.url("/login").toString()))
        assertEquals(LiveResult.Failed("Redirect to /terms"), result(302, location = "/terms"))
    }

    @Test fun cancelledCoroutineEndsHangingCall() = runBlocking {
        val arrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                arrived.countDown()
                release.await(10, TimeUnit.SECONDS)
                return MockResponse.Builder().code(200).build()
            }
        }
        val call = http.newCall(Request.Builder().url(server.url("/slow")).build())
        val job = launch(Dispatchers.IO) {
            try {
                call.executeCancellable { it.code }
            } catch (e: IOException) {
                // The cancelled call ends like a broken connection; the clients handle that the same way.
                assertTrue("$e", call.isCanceled())
            }
        }
        try {
            assertTrue(arrived.await(5, TimeUnit.SECONDS))
            withTimeout(3_000) { job.cancelAndJoin() }
            assertTrue(call.isCanceled())
        } finally {
            release.countDown()
        }
    }
}
