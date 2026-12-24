package io.github.blackwellcode.streamvault

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
import java.util.concurrent.atomic.AtomicInteger

/** Live status of the channel list is periodically refreshed from the server automatically. */
@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModelLivePollTest {
    private lateinit var server: MockWebServer
    private lateinit var main: ExecutorService
    private val channelCalls = AtomicInteger()
    private val created = mutableListOf<AppViewModel>()

    /** Response for each request to `/api/app/channels` (1-based). */
    @Volatile private var channelsResponse: (Int) -> MockResponse = { channels(live = true) }

    @Before fun setUp() {
        main = Executors.newSingleThreadExecutor()
        Dispatchers.setMain(main.asCoroutineDispatcher())
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/api/app/channels" -> channelsResponse(channelCalls.incrementAndGet())
                else -> MockResponse.Builder().code(404).build()
            }
        }
        server.start()
    }

    @After fun tearDown() {
        // The polling loop runs on Dispatchers.Main; without cancellation it would keep running on the next
        // test's test dispatcher and keep advanceUntilIdle() busy forever.
        created.forEach { it.viewModelScope.cancel() }
        server.close()
        Dispatchers.resetMain()
        main.shutdownNow()
    }

    private fun channels(live: Boolean) = MockResponse.Builder().code(200)
        .addHeader("Content-Type", "application/json")
        .body("""{"role":"user","channels":[{"name":"pixelharbor","live":$live,"twitch_live":$live}]}""")
        .build()

    private fun vm(): AppViewModel {
        val storage = InMemoryCookieStorage()
        storage.save("session=abc; expires=Fri, 31 Dec 2100 23:59:59 GMT; path=/")
        val client = StreamVaultClient(
            baseUrl = server.url("/"),
            cookieJar = SessionCookieJar(server.hostName, storage, requireHttps = false),
            logError = { _, _ -> },
        )
        return AppViewModel(client, PositionStore(Prefs(null)), ServerStore(Prefs(null)), channelPollMs = 150).also { created += it }
    }

    private fun waitFor(what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!cond()) {
            check(System.currentTimeMillis() < end) { "Timeout: $what" }
            Thread.sleep(20)
        }
    }

    @Test fun streamEndIsShownWithoutManualRefresh() {
        channelsResponse = { n -> channels(live = n == 1) }
        val vm = vm()
        waitFor("first list") { vm.state.value.library.channels != null }
        assertTrue(vm.state.value.library.channels!!.single().live)
        waitFor("offline after poll") { vm.state.value.library.channels?.single()?.live == false }
        assertFalse(vm.state.value.library.channelsLoading)
    }

    @Test fun serverErrorKeepsLastListWithoutErrorText() {
        channelsResponse = { n -> if (n == 1) channels(live = true) else MockResponse.Builder().code(500).build() }
        val vm = vm()
        waitFor("first list") { vm.state.value.library.channels != null }
        waitFor("multiple failed polls") { channelCalls.get() >= 3 }
        assertTrue(vm.state.value.library.channels!!.single().live)
        assertNull(vm.state.value.library.channelsError)
        assertTrue(vm.state.value.loggedIn)
    }

    @Test fun expiredSessionStopsPolling() {
        channelsResponse = { n -> if (n == 1) channels(live = true) else MockResponse.Builder().code(401).build() }
        val vm = vm()
        waitFor("signed-out") { channelCalls.get() >= 2 && !vm.state.value.loggedIn }
        val calls = channelCalls.get()
        Thread.sleep(600)
        assertEquals(calls, channelCalls.get())
    }
}
