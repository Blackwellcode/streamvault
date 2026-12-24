package io.github.blackwellcode.streamvault.data

import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerAddressTest {
    private fun parsed(input: String): String? = (ServerAddress.parse(input) as? ServerAddress.Valid)?.url?.toString()

    @Test
    fun publicHostsDefaultToHttps() {
        assertEquals("https://vault.example.com/", parsed(" vault.example.com "))
        assertEquals("https://vault.example.com:8443/", parsed("https://vault.example.com:8443/login?next=/x#top"))
    }

    @Test
    fun homeNetworkDefaultsToHttp() {
        assertEquals("http://192.168.1.20:8000/", parsed("192.168.1.20:8000"))
        assertEquals("http://localhost:8000/", parsed("localhost:8000"))
        assertEquals("http://nas.local/", parsed("nas.local"))
        assertEquals("http://[fd12:3456::1]:8000/", parsed("[fd12:3456::1]:8000"))
        assertEquals("https://nas.local/", parsed("https://nas.local"))
    }

    @Test
    fun plainHttpToPublicHostsIsRefused() {
        listOf("http://vault.example.com", "http://8.8.8.8", "http://172.32.0.1", "http://192.168.1.20.example.com",
            "http://10.example.com", "http://[2001:db8::1]").forEach {
            assertEquals(it, ServerAddress.NeedsHttps, ServerAddress.parse(it))
        }
    }

    @Test
    fun rejectsUnusableInput() {
        listOf("", "   ", "ftp://nas.local", "https://user:secret@vault.example.com", "two words", "https://").forEach {
            assertEquals(it, ServerAddress.Invalid, ServerAddress.parse(it))
        }
    }

    @Test
    fun displayAddressRoundTrips() {
        listOf("vault.example.com", "192.168.1.20:8000", "https://nas.local").forEach {
            assertEquals(it, parsed(it)!!.toHttpUrl().displayAddress())
        }
    }

    @Test
    fun sessionCookieStaysWithTheServerThatIssuedIt() {
        val jar = SessionCookieJar("vault.example.com", InMemoryCookieStorage())
        val home = "http://192.168.1.20:8000/".toHttpUrl()
        jar.useServer(home)
        val cookie = Cookie.Builder().name("session").value("s").hostOnlyDomain(home.host).expiresAt(Long.MAX_VALUE).build()
        jar.saveFromResponse(home, listOf(cookie))
        assertTrue(jar.hasSession())
        assertEquals(1, jar.loadForRequest(home).size)
        assertTrue(jar.loadForRequest("http://192.168.1.20:9000/".toHttpUrl()).isEmpty())
        assertTrue(jar.loadForRequest("http://192.168.1.21:8000/".toHttpUrl()).isEmpty())

        jar.useServer(home)
        assertTrue(jar.hasSession())
        jar.useServer("https://vault.example.com/".toHttpUrl())
        assertFalse(jar.hasSession())
        assertTrue(jar.loadForRequest(home).isEmpty())
    }

    @Test
    fun restoredSessionKeepsWorkingAfterARestart() {
        val storage = InMemoryCookieStorage()
        val home = "http://192.168.1.20:8000/".toHttpUrl()
        val cookie = Cookie.Builder().name("session").value("s").hostOnlyDomain(home.host).expiresAt(4102444800000).build()
        SessionCookieJar(home, storage).saveFromResponse(home, listOf(cookie))
        assertEquals(1, SessionCookieJar(home, storage).loadForRequest(home).size)
    }
}
