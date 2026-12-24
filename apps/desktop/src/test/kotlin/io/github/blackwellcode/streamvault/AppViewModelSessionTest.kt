package io.github.blackwellcode.streamvault

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import io.github.blackwellcode.streamvault.data.InMemoryCookieStorage
import io.github.blackwellcode.streamvault.data.StreamVaultClient
import io.github.blackwellcode.streamvault.data.SessionCookieJar
import io.github.blackwellcode.streamvault.platform.Prefs
import io.github.blackwellcode.streamvault.player.PositionStore
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModelSessionTest {
    private lateinit var server: MockWebServer
    private lateinit var main: ExecutorService
    private val created = mutableListOf<AppViewModel>()
    @Volatile private var confirmationRejects = true
    @Volatile private var channelsBody = """{"role":"user","channels":[]}"""

    @Before fun setUp() {
        main = Executors.newSingleThreadExecutor()
        Dispatchers.setMain(main.asCoroutineDispatcher())
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/api/dashboard/recent_vods" -> MockResponse.Builder().code(401).build()
                "/api/app/channels" -> if (confirmationRejects) MockResponse.Builder().code(401).build() else channels()
                else -> MockResponse.Builder().code(404).build()
            }
        }
        server.start()
    }

    @After fun tearDown() {
        created.forEach { it.viewModelScope.cancel() }
        server.close()
        Dispatchers.resetMain()
        main.shutdownNow()
    }

    private fun channels() = MockResponse.Builder().code(200)
        .addHeader("Content-Type", "application/json")
        .body(channelsBody)
        .build()

    private fun vm(): AppViewModel {
        val storage = InMemoryCookieStorage()
        storage.save("session=abc; expires=Fri, 31 Dec 2100 23:59:59 GMT; path=/")
        val client = StreamVaultClient(
            baseUrl = server.url("/"),
            cookieJar = SessionCookieJar(server.hostName, storage, requireHttps = false),
            logError = { _, _ -> },
        )
        return AppViewModel(client, PositionStore(Prefs(null)), ServerStore(Prefs(null)), channelPollMs = 0).also { created += it }
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < end) { "Timeout: $what" }
            Thread.sleep(20)
        }
    }

    @Test fun confirmed401SignsOut() {
        confirmationRejects = true
        val vm = vm()
        waitFor("confirmed sign-out") { !vm.state.value.starting && !vm.state.value.loggedIn }
        assertFalse(vm.state.value.loggedIn)
    }

    @Test fun single401WithValidCrossCheckKeepsSession() {
        confirmationRejects = false
        val vm = vm()
        waitFor("cross-check and channel list") { !vm.state.value.starting && vm.state.value.library.channels != null }
        assertTrue(vm.state.value.loggedIn)
    }

    @Test fun twitchBrowserIsOfferedToAdminsOnly() {
        confirmationRejects = false
        fun offered(body: String): Boolean {
            channelsBody = body
            val vm = vm()
            waitFor("channel list") { !vm.state.value.starting && vm.state.value.library.channels != null }
            return vm.state.value.library.twitchBrowser
        }
        assertTrue(offered("""{"role":"admin","channels":[],"twitch_browser":true}"""))
        assertFalse("not an admin", offered("""{"role":"user","channels":[],"twitch_browser":true}"""))
        assertFalse("the server does not offer it", offered("""{"role":"admin","channels":[]}"""))
    }
}
