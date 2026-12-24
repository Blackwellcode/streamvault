package io.github.blackwellcode.streamvault.desktop.media

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Test

class MediaProxyErrorTest {
    @Test fun unreachableUpstreamReturnsBadGateway() {
        val upstream = MockWebServer()
        upstream.start()
        val upstreamUrl = upstream.url("/")
        upstream.close()
        val proxy = MediaProxy(OkHttpClient.Builder().retryOnConnectionFailure(false).build(), upstreamUrl).start()
        try {
            val url = proxy.proxyUrl("/media/test.mp4")
            OkHttpClient().newCall(Request.Builder().url(url).build()).execute().use { response ->
                assertEquals(502, response.code)
            }
        } finally {
            proxy.close()
        }
    }

    /** A restarting worker process of the server causes a single 502; VLC would end the live stream at once. */
    @Test fun retriesOnceFailingSegment() = withProxy { upstream, get ->
        upstream.enqueue(MockResponse.Builder().code(502).body("Bad Gateway").build())
        upstream.enqueue(MockResponse.Builder().code(200).body("segment").build())
        assertEquals(200 to "segment", get())
        assertEquals(2, upstream.requestCount)
    }

    @Test fun retriesAfterDroppedConnection() = withProxy { upstream, get ->
        upstream.enqueue(MockResponse.Builder().onRequestStart(SocketEffect.CloseSocket()).build())
        upstream.enqueue(MockResponse.Builder().code(200).body("segment").build())
        assertEquals(200 to "segment", get())
    }

    @Test fun givesUpAfterThreeAttempts() = withProxy { upstream, get ->
        repeat(4) { upstream.enqueue(MockResponse.Builder().code(502).build()) }
        assertEquals(502, get().first)
        assertEquals(3, upstream.requestCount)
    }

    @Test fun doesNotRetryMissingSegment() = withProxy { upstream, get ->
        repeat(2) { upstream.enqueue(MockResponse.Builder().code(404).build()) }
        assertEquals(404, get().first)
        assertEquals(1, upstream.requestCount)
    }

    private fun withProxy(block: (MockWebServer, () -> Pair<Int, String>) -> Unit) {
        val upstream = MockWebServer().apply { start() }
        val proxy = MediaProxy(OkHttpClient.Builder().retryOnConnectionFailure(false).build(), upstream.url("/")).start()
        try {
            block(upstream) {
                val url = proxy.proxyUrl("/live/segment/demo_channel/seg_00001.ts")
                OkHttpClient().newCall(Request.Builder().url(url).build()).execute().use { it.code to it.body.string() }
            }
        } finally {
            proxy.close()
            upstream.close()
        }
    }
}
