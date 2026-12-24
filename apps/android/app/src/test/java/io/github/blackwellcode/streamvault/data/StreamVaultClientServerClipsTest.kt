package io.github.blackwellcode.streamvault.data

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class StreamVaultClientServerClipsTest {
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

    @Test fun serverClipsReturnsListAndLimit() = runBlocking {
        server.enqueue(MockResponse.Builder().code(200).body("""{"can_delete":true,"clips":[]}""").build())
        val result = client.serverClips(25)
        assertTrue(result is ApiResult.Ok)
        assertEquals(true, (result as ApiResult.Ok).value.canDelete)
        assertTrue(server.takeRequest().requestLine.contains("limit=25"))
    }

    @Test fun serverClipsMapsUnauthorizedAndForbidden() = runBlocking {
        server.enqueue(MockResponse.Builder().code(401).body("""{"error":"login_required"}""").build())
        assertEquals(ApiResult.LoggedOut, client.serverClips())
        server.enqueue(MockResponse.Builder().code(403).body("""{"error":"vods_not_allowed"}""").build())
        assertEquals(ApiResult.Forbidden, client.serverClips())
    }

    @Test fun deleteClipSuccessAndFalseResponse() = runBlocking {
        server.enqueue(MockResponse.Builder().code(200).body(csrfPage).build())
        server.enqueue(MockResponse.Builder().code(200).body("""{"success":true}""").build())
        assertEquals(ClipDeleteResult.Deleted, client.deleteClip("beta", "clip.mp4"))
        server.takeRequest()
        val request = server.takeRequest()
        assertEquals("/clip/delete/beta/clip.mp4", request.requestLine.substringAfter(' ').substringBefore(' '))
        assertEquals("token1", request.headers["X-CSRFToken"])
        assertEquals("XMLHttpRequest", request.headers["X-Requested-With"])

        server.enqueue(MockResponse.Builder().code(200).body("""{"success":false}""").build())
        assertEquals(ClipDeleteResult.NotDeleted, client.deleteClip("beta", "clip.mp4"))
    }

    @Test fun deleteClipUnauthorizedIsLoggedOut() = runBlocking {
        server.enqueue(MockResponse.Builder().code(200).body(csrfPage).build())
        server.enqueue(MockResponse.Builder().code(401).build())
        assertEquals(ClipDeleteResult.LoggedOut, client.deleteClip("beta", "clip.mp4"))
    }

    @Test fun deleteClipRetriesForbiddenOnceWithFreshCsrf() = runBlocking {
        server.enqueue(MockResponse.Builder().code(200).body(csrfPage).build())
        server.enqueue(MockResponse.Builder().code(403).build())
        server.enqueue(MockResponse.Builder().code(200).body(csrfPage.replace("token1", "token2")).build())
        server.enqueue(MockResponse.Builder().code(403).build())
        assertEquals(ClipDeleteResult.Forbidden, client.deleteClip("beta", "clip.mp4"))
        server.takeRequest()
        assertEquals("token1", server.takeRequest().headers["X-CSRFToken"])
        server.takeRequest()
        assertEquals("token2", server.takeRequest().headers["X-CSRFToken"])
    }
}
