package io.github.blackwellcode.streamvault

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import io.github.blackwellcode.streamvault.admin.AdminClient
import io.github.blackwellcode.streamvault.admin.AdminResult

class AdminTwitchRecorderTest {
    private lateinit var server: MockWebServer
    private lateinit var recorder: AdminTwitchRecorder

    @Before fun setUp() {
        server = MockWebServer()
        server.start()
        recorder = AdminTwitchRecorder(AdminClient({ server.url("/") }, OkHttpClient.Builder().followRedirects(false).build()) { _, _ -> })
    }

    @After fun tearDown() = server.close()

    private fun enqueue(body: String) = server.enqueue(MockResponse.Builder().code(200).body(body).build())

    private fun source(name: String, platform: String, record: Int) = """{"name":"$name","platform":"$platform","record":$record}"""

    @Test fun `only Twitch channels with their recording state`() = runBlocking {
        enqueue(
            """{"failed":[],"channels":{"archives":[{"archive":"a","sources":[${source("a", "twitch", 1)},""" +
                """${source("a1_youtube", "youtube", 1)}]},{"archive":"b","sources":[${source("b", "twitch", 0)}]}]}}""",
        )
        assertEquals(AdminResult.Ok(mapOf("a" to true, "b" to false)), recorder.sources())
    }

    @Test fun `a missing channel list never counts as empty`() = runBlocking {
        enqueue("""{"failed":["channels"],"channels":null}""")
        assertTrue(recorder.sources() is AdminResult.Failed)
    }

    @Test fun `a new server without channels is really empty`() = runBlocking {
        enqueue("""{"failed":[],"channels":{"archives":[]}}""")
        assertEquals(AdminResult.Ok(emptyMap<String, Boolean>()), recorder.sources())
    }

    @Test fun `registering and toggling call the matching routes`() = runBlocking {
        enqueue("""{"csrf_token":"t"}""")
        enqueue("""{"ok":true,"msg":"added"}""")
        enqueue("""{"ok":true}""")
        assertTrue(recorder.add("demo_channel") is AdminResult.Ok)
        assertTrue(recorder.setRecord("demo_channel", false) is AdminResult.Ok)
        server.takeRequest() // Token
        val add = server.takeRequest()
        assertEquals("/channels/add", add.url.encodedPath)
        val fields = add.body!!.utf8()
        assertTrue(fields, "channel=demo_channel" in fields && "mode=record" in fields)
        val record = server.takeRequest()
        assertEquals("/channels/source_record/demo_channel", record.url.encodedPath)
        assertTrue("enabled=0" in record.body!!.utf8())
    }

    @Test fun `a name of the YouTube sources is not registered`() = runBlocking {
        assertTrue(recorder.add("demo_youtube") is AdminResult.Failed)
        assertEquals(0, server.requestCount)
    }
}
