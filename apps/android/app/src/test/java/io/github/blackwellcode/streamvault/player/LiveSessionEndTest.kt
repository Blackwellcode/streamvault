package io.github.blackwellcode.streamvault.player

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.data.LiveChatLine
import io.github.blackwellcode.streamvault.data.LiveResult
import io.github.blackwellcode.streamvault.data.LiveStatus

/** Stream ending via the player (STATE_ENDED): reconnect first, go offline only after that and only from playback. */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveSessionEndTest {

    private class ReadyApi : LiveApi {
        var ready = true
        var twitchLive: Boolean? = null
        override suspend fun ready(key: String): LiveResult<LiveStatus> =
            LiveResult.Ok(LiveStatus(ready, twitchLive, "", "", null, "https://example.test/live/$key.m3u8"))

        override suspend fun chat(key: String, since: Double): LiveResult<List<LiveChatLine>> =
            LiveResult.Ok(emptyList())

        override fun playlistUrl(key: String): String = "https://example.test/live/$key.m3u8"
    }

    private fun TestScope.newSession(api: LiveApi) = LiveSession(
        scope = backgroundScope,
        api = api,
        clock = { testScheduler.currentTime },
    )

    /** Brief interruption: the server keeps delivering, so playback runs again after reconnecting. */
    @Test
    fun streamEndedReconnectsWhileServerIsLive() = runTest {
        val session = newSession(ReadyApi())
        session.start("testchannel", "Test channel")
        testScheduler.runCurrent()
        val playing = LivePhase.Playing("https://example.test/live/testchannel.m3u8")
        assertEquals(playing, session.state.value.phase)

        session.onStreamEnded()
        assertTrue(session.state.value.phase is LivePhase.Reconnecting)

        testScheduler.advanceTimeBy(5_000)
        testScheduler.runCurrent()
        assertEquals(playing, session.state.value.phase)
    }

    @Test
    fun streamEndedGoesOfflineWhenServerHasNoStream() = runTest {
        val api = ReadyApi()
        val session = newSession(api)
        session.start("testchannel", "Test channel")
        testScheduler.runCurrent()
        api.ready = false
        api.twitchLive = false

        session.onStreamEnded()
        testScheduler.advanceTimeBy(60_000)
        testScheduler.runCurrent()

        assertEquals(LivePhase.Offline, session.state.value.phase)
    }

    /** The old playlist is still on the server: a second end shortly afterwards stops it, otherwise it would loop. */
    @Test
    fun secondEndShortlyAfterGoesOffline() = runTest {
        val session = newSession(ReadyApi())
        session.start("testchannel", "Test channel")
        testScheduler.runCurrent()
        session.onStreamEnded()
        testScheduler.advanceTimeBy(5_000)
        testScheduler.runCurrent()
        session.onPlaying()

        session.onStreamEnded()

        assertEquals(LivePhase.Offline, session.state.value.phase)
    }

    /** The server still keeps the old playlist ready, but Twitch reports offline: do not play it again. */
    @Test
    fun oldPlaylistIsNotReplayedWhenTwitchIsOffline() = runTest {
        val api = ReadyApi()
        val session = newSession(api)
        session.start("testchannel", "Test channel")
        testScheduler.runCurrent()
        api.twitchLive = false

        session.onStreamEnded()
        testScheduler.advanceTimeBy(5_000)
        testScheduler.runCurrent()

        assertEquals(LivePhase.Offline, session.state.value.phase)
    }

    @Test
    fun watchedOnlyWhileActiveAndAttended() = runTest {
        val api = ReadyApi()
        val session = newSession(api)
        val seen = mutableListOf<String?>()
        backgroundScope.launch { session.watched.collect { seen += it } }
        testScheduler.runCurrent()
        session.start("testchannel", "Test channel")
        testScheduler.runCurrent()
        session.setPollConditions(playbackRunning = true, foreground = false)
        testScheduler.runCurrent()
        assertEquals("Audio in the background counts", listOf(null, "testchannel"), seen)
        session.setPollConditions(playbackRunning = false, foreground = false)
        testScheduler.runCurrent()
        assertEquals("paused in the background does not count", null, seen.last())
        session.setPollConditions(playbackRunning = true, foreground = true)
        testScheduler.runCurrent()
        assertEquals("testchannel", seen.last())
        api.twitchLive = false
        session.onStreamEnded()
        testScheduler.advanceTimeBy(5_000)
        testScheduler.runCurrent()
        assertEquals("offline does not count", null, seen.last())
    }

    @Test
    fun secondEndLongAfterReconnectsAgain() = runTest {
        val session = newSession(ReadyApi())
        session.start("testchannel", "Test channel")
        testScheduler.runCurrent()
        repeat(2) {
            session.onStreamEnded()
            testScheduler.advanceTimeBy(5_000)
            testScheduler.runCurrent()
            assertTrue("Round $it", session.state.value.phase is LivePhase.Playing)
            session.onPlaying()
            testScheduler.advanceTimeBy(90_000)
        }
    }

    @Test
    fun streamEndedWhileWaitingIsIgnored() = runTest {
        val api = ReadyApi().apply { ready = false }
        val session = newSession(api)
        session.start("testchannel", "Test channel")
        testScheduler.runCurrent()
        val before = session.state.value.phase

        session.onStreamEnded()

        assertEquals(before, session.state.value.phase)
    }

    @Test
    fun streamEndedWithoutChannelIsIgnored() = runTest {
        val session = newSession(ReadyApi())

        session.onStreamEnded()

        assertEquals(LivePhase.Idle, session.state.value.phase)
    }
}
