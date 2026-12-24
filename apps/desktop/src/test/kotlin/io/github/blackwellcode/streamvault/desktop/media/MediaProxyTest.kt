package io.github.blackwellcode.streamvault.desktop.media

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress

class MediaProxyTest {
    private lateinit var upstream: MockWebServer
    private lateinit var proxy: MediaProxy
    private val plain = OkHttpClient()

    @Before
    fun setUp() {
        upstream = MockWebServer()
        upstream.start()
        val withCookie = OkHttpClient.Builder()
            .addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("Cookie", "session=abc").build())
            }
            .build()
        proxy = MediaProxy(withCookie, upstream.url("/")).start()
    }

    @After
    fun tearDown() {
        proxy.close()
        upstream.close()
    }

    @Test
    fun forwardsRangeAndCookieAndReturnsPartialContent() {
        upstream.enqueue(
            MockResponse.Builder()
                .code(206)
                .addHeader("Content-Type", "video/mp4")
                .addHeader("Content-Range", "bytes 0-3/10")
                .addHeader("Accept-Ranges", "bytes")
                .body("abcd")
                .build(),
        )
        val url = proxy.proxyUrl("/media/samplechannel/vod.mp4?x=1")
        plain.newCall(Request.Builder().url(url).header("Range", "bytes=0-3").build()).execute().use { resp ->
            assertEquals(206, resp.code)
            assertEquals("bytes 0-3/10", resp.header("Content-Range"))
            assertEquals("abcd", resp.body.string())
        }
        val recorded = upstream.takeRequest()
        assertEquals("/media/samplechannel/vod.mp4?x=1", recorded.target)
        assertEquals("bytes=0-3", recorded.headers["Range"])
        assertEquals("session=abc", recorded.headers["Cookie"])
    }

    @Test
    fun reachesServerWithIpv6Address() {
        val v6 = MockWebServer()
        v6.start(InetAddress.getByName("::1"), 0)
        v6.enqueue(MockResponse.Builder().body("ok").build())
        MediaProxy(plain, "http://[::1]:${v6.port}/".toHttpUrl()).start().use { p ->
            plain.newCall(Request.Builder().url(p.proxyUrl("/media/a%20b.mp4?x=1")).build()).execute().use { resp ->
                assertEquals(200, resp.code)
            }
        }
        assertEquals("/media/a%20b.mp4?x=1", v6.takeRequest().target)
        v6.close()
    }

    @Test
    fun emptyBodyHasContentLengthZeroAndIsNotChunked() {
        upstream.enqueue(
            MockResponse.Builder()
                .code(206)
                .addHeader("Content-Type", "video/mp4")
                .addHeader("Content-Range", "bytes */10")
                .build(),
        )
        val url = proxy.proxyUrl("/media/a.mp4")
        plain.newCall(Request.Builder().url(url).header("Range", "bytes=10-").build()).execute().use { resp ->
            assertEquals(206, resp.code)
            assertEquals(listOf("0"), resp.headers("Content-Length"))
            assertEquals(null, resp.header("Transfer-Encoding"))
            assertEquals("", resp.body.string())
        }
    }

    @Test
    fun forwardsContentLengthExactlyOnce() {
        upstream.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "video/mp4").body("abcdef").build())
        plain.newCall(Request.Builder().url(proxy.proxyUrl("/media/a.mp4")).build()).execute().use { resp ->
            assertEquals(listOf("6"), resp.headers("Content-Length"))
            assertEquals("abcdef", resp.body.string())
        }
    }

    @Test
    fun rejectsWrongSecret() {
        val good = proxy.proxyUrl("/media/a.mp4")
        val bad = good.replaceFirst(Regex("/[0-9a-f]{48}/"), "/" + "0".repeat(48) + "/")
        plain.newCall(Request.Builder().url(bad).build()).execute().use { resp ->
            assertEquals(403, resp.code)
        }
        assertEquals(0, upstream.requestCount)
    }

    @Test
    fun rejectsPost() {
        val url = proxy.proxyUrl("/media/a.mp4")
        plain.newCall(Request.Builder().url(url).post("x".toRequestBody()).build()).execute().use { resp ->
            assertEquals(405, resp.code)
        }
        assertEquals(0, upstream.requestCount)
    }

    @Test
    fun rewritesPlaylistSoSegmentsGoThroughProxy() {
        upstream.enqueue(
            MockResponse.Builder()
                .addHeader("Content-Type", "application/vnd.apple.mpegurl")
                .body("#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"/key/1\"\nseg1.ts\n/live/segment/k/seg2.ts\nhttps://cdn.example.org/x.ts\n")
                .build(),
        )
        val url = proxy.proxyUrl("/live/playlist/samplechannel/index.m3u8")
        val body = plain.newCall(Request.Builder().url(url).build()).execute().use { it.body.string() }
        val prefix = url.substringBefore("/live/playlist/")
        assertTrue(body, body.contains("URI=\"$prefix/key/1\""))
        assertTrue(body, body.contains("$prefix/live/playlist/samplechannel/seg1.ts"))
        assertTrue(body, body.contains("$prefix/live/segment/k/seg2.ts"))
        assertTrue(body, body.contains("https://cdn.example.org/x.ts"))
        assertFalse(body, body.contains(upstream.url("/").toString()))
    }

    @Test
    fun proxyUrlRefusesForeignHost() {
        val result = runCatching { proxy.proxyUrl("https://evil.example.com/a.mp4") }
        assertTrue(result.isFailure)
    }

    @Test
    fun rewritePlaylistKeepsCommentsAndBlankLines() {
        val base = "https://vault.example.com/hls/a/index.m3u8".toHttpUrl()
        val out = MediaProxy.rewritePlaylist("#EXTM3U\n\n#EXTINF:2.0,\nseg.ts", base) { "P" + it.encodedPath }
        assertEquals("#EXTM3U\n\n#EXTINF:2.0,\nP/hls/a/seg.ts", out)
    }
}
