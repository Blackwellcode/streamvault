package io.github.blackwellcode.streamvault.data

import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionCookieJarTest {

    private val host = "example.test"
    private val url: HttpUrl = "https://example.test/".toHttpUrl()
    private val httpUrl: HttpUrl = "http://example.test/".toHttpUrl()
    private val otherUrl: HttpUrl = "https://other.test/".toHttpUrl()

    private fun sessionCookie(value: String, expiresAt: Long): Cookie =
        Cookie.Builder()
            .name(SessionCookieJar.SESSION_COOKIE)
            .value(value)
            .hostOnlyDomain(host)
            .path("/")
            .expiresAt(expiresAt)
            .build()

    @Test
    fun cookieOfOtherHostIsIgnoredAndNeverDelivered() {
        val now = 1_000L
        val jar = SessionCookieJar(host, InMemoryCookieStorage(), clock = { now })
        val foreign = Cookie.Builder()
            .name(SessionCookieJar.SESSION_COOKIE)
            .value("foreign")
            .domain("other.test")
            .path("/")
            .expiresAt(5_000L)
            .build()

        jar.saveFromResponse(otherUrl, listOf(foreign))

        assertFalse(jar.hasSession())
        assertTrue(jar.loadForRequest(otherUrl).isEmpty())
        assertTrue(jar.loadForRequest(url).isEmpty())
    }

    @Test
    fun maxAgeCookieIsPersistedAndReloadedByNewJar() {
        val now = 1_000L
        val storage = InMemoryCookieStorage()
        val jar1 = SessionCookieJar(host, storage, clock = { now })

        jar1.saveFromResponse(url, listOf(sessionCookie("abc", expiresAt = now + 1_000L)))
        assertTrue(jar1.hasSession())

        val jar2 = SessionCookieJar(host, storage, clock = { now })
        assertTrue(jar2.hasSession())
        val sent = jar2.loadForRequest(url)
        assertEquals(1, sent.size)
        assertEquals("abc", sent.single().value)
    }

    @Test
    fun expiredCookieIsRemovedOnLoadForRequest() {
        var now = 1_000L
        val storage = InMemoryCookieStorage()
        val jar = SessionCookieJar(host, storage, clock = { now })

        jar.saveFromResponse(url, listOf(sessionCookie("abc", expiresAt = 1_500L)))
        assertEquals(1, jar.loadForRequest(url).size)

        now = 2_000L
        assertTrue(jar.loadForRequest(url).isEmpty())
        assertNull(storage.load())
        assertFalse(jar.hasSession())
    }

    @Test
    fun clearEmptiesStorage() {
        val storage = InMemoryCookieStorage()
        val jar = SessionCookieJar(host, storage, clock = { 1_000L })

        jar.saveFromResponse(url, listOf(sessionCookie("abc", expiresAt = 5_000L)))
        assertNotNull(storage.load())

        jar.clear()

        assertNull(storage.load())
        assertFalse(jar.hasSession())
    }

    @Test
    fun httpCookieIsIgnoredWhenHttpsIsRequired() {
        val jar = SessionCookieJar(host, InMemoryCookieStorage(), clock = { 1_000L })

        jar.saveFromResponse(httpUrl, listOf(sessionCookie("abc", expiresAt = 5_000L)))

        assertFalse(jar.hasSession())
        assertTrue(jar.loadForRequest(httpUrl).isEmpty())
        assertTrue(jar.loadForRequest(url).isEmpty())
    }
}
