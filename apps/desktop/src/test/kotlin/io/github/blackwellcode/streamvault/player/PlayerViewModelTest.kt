package io.github.blackwellcode.streamvault.player

import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import io.github.blackwellcode.streamvault.data.InMemoryCookieStorage
import io.github.blackwellcode.streamvault.data.StreamVaultClient
import io.github.blackwellcode.streamvault.data.SessionCookieJar
import io.github.blackwellcode.streamvault.data.Vod
import io.github.blackwellcode.streamvault.desktop.player.PlaybackState
import io.github.blackwellcode.streamvault.desktop.player.VideoPlayer
import io.github.blackwellcode.streamvault.platform.Prefs

/** Interplay of viewer slot, sleep timer and pause; virtual time, local server, fake player. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlayerViewModelTest {
    private class FakePlayer : VideoPlayer {
        override val state = MutableStateFlow(PlaybackState())
        private fun playing(on: Boolean) = state.update { it.copy(isPlaying = on) }
        override fun open(upstreamUrl: String, startMs: Long, play: Boolean, extraOptions: List<String>, knownDurationMs: Long) {
            state.value = PlaybackState(positionMs = startMs, durationMs = knownDurationMs, isPlaying = play)
        }
        override fun play() = playing(true)
        override fun pause() = playing(false)
        override fun togglePause() = playing(!state.value.isPlaying)
        override fun seekTo(ms: Long) = state.update { it.copy(positionMs = ms) }
        override fun seekBy(deltaMs: Long) = seekTo(state.value.positionMs + deltaMs)
        override fun setRate(rate: Float) = Unit
        override fun setVolume(volume: Int) = setVolumeKeepingMute(volume)
        override fun setVolumeKeepingMute(volume: Int) = state.update { it.copy(volume = volume) }
        override fun setMuted(muted: Boolean) = Unit
        override fun release() = Unit
    }

    private val dispatcher = StandardTestDispatcher()
    private val time = dispatcher.scheduler
    private val server = MockWebServer()
    private val granted = """{"ok":true,"code":"ok","heartbeat_sec":15}"""
    private val slotAnswer = AtomicReference(granted)
    private val player = FakePlayer()
    private val positions = PositionStore(Prefs(null))
    private lateinit var vm: PlayerViewModel

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/" -> MockResponse.Builder().code(200).body("""<meta name="csrf-token" content="t">""").build()
                "/api/vod/slot", "/api/vod/slot/heartbeat" -> slotAnswer.get().let {
                    MockResponse.Builder().code(if (it == granted) 200 else 429).body(it).build()
                }
                else -> MockResponse.Builder().code(404).build()
            }
        }
        server.start()
        val client = StreamVaultClient(
            server.url("/"), SessionCookieJar(server.hostName, InMemoryCookieStorage(), requireHttps = false),
            logError = { _, _ -> },
        )
        vm = PlayerViewModel(client, positions, PlayerPrefs(Prefs(null)), { player }, CoroutineScope(Job() + Dispatchers.IO)) { time.currentTime }
    }

    @After fun tearDown() {
        vm.close()
        time.runCurrent()
        server.close()
        Dispatchers.resetMain()
    }

    private fun vod(url: String) = Vod("demo_channel", "a.mp4", "A", "", 3600, 1, null, "", url, server.url("/chat").toString())
    private fun openRemote() = vm.open(vod(server.url("/media").toString()))
    private fun openLocal() = vm.openLocal(vod("file:///a.mp4")) { emptyList() }

    /** Lets real network answers arrive while the virtual time advances in small steps. */
    private fun waitFor(what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!cond()) {
            check(System.currentTimeMillis() < end) { "Timeout: $what (${vm.state.value.phase})" }
            time.advanceTimeBy(200)
            time.runCurrent()
            Thread.sleep(5)
        }
    }

    private fun ready() = vm.state.value.phase == PlayerPhase.Ready
    private fun busy() = vm.state.value.phase is PlayerPhase.Busy

    @Test fun sleepTimerWhileWaitingForSlotPreventsStart() {
        slotAnswer.set(BUSY)
        openRemote()
        waitFor("busy") { busy() }
        vm.setSleepTimer(SleepTimerOption.Min15)
        time.advanceTimeBy(16 * 60_000L)
        waitFor("timer expired") { vm.state.value.sleepTimer.option == SleepTimerOption.Off }
        // Space key while there is nothing to start yet: does not lift the hold.
        vm.togglePause()
        slotAnswer.set(granted)
        waitFor("slot") { ready() }
        assertFalse(player.state.value.isPlaying)
        assertEquals("timeline already works", 3_600_000L, player.state.value.durationMs)
        vm.togglePause()
        assertTrue("starts on request", player.state.value.isPlaying)
    }

    @Test fun withoutSleepTimerVideoStartsAfterWaiting() {
        slotAnswer.set(BUSY)
        openRemote()
        waitFor("busy") { busy() }
        slotAnswer.set(granted)
        waitFor("slot") { ready() }
        assertTrue(player.state.value.isPlaying)
    }

    @Test fun spaceKeyDoesNotResumeWithoutSlot() {
        openRemote()
        waitFor("slot") { ready() && player.state.value.isPlaying }
        slotAnswer.set(BUSY)
        waitFor("slot lost") { busy() }
        assertFalse(player.state.value.isPlaying)
        vm.togglePause()
        assertFalse(player.state.value.isPlaying)
    }

    @Test fun localFileRemembersPositionDuringPlayback() {
        openLocal()
        waitFor("open") { ready() }
        player.seekTo(600_000L)
        time.advanceTimeBy(16_000L)
        time.runCurrent()
        assertEquals(600_000L, positions.get("demo_channel", "a.mp4"))
    }

    private companion object {
        const val BUSY = """{"ok":false,"code":"busy","message":"busy","retry_after":5}"""
    }
}
