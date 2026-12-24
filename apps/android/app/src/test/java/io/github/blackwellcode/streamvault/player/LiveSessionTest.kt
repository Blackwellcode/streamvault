package io.github.blackwellcode.streamvault.player

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.data.LiveChatLine
import io.github.blackwellcode.streamvault.data.LiveResult
import io.github.blackwellcode.streamvault.data.LiveStatus

/**
 * LiveSession with virtual time and a fake interface: readiness, offline, task,
 * chat ring buffer, reconnect backoff and keep-alive. All data is made up.
 */
class LiveSessionTest {

    private fun status(
        ready: Boolean = false,
        twitchLive: Boolean? = null,
        title: String = "",
        game: String = "",
        viewers: Int? = null,
        playlistUrl: String? = null,
    ) = LiveStatus(
        ready = ready,
        twitchLive = twitchLive,
        title = title,
        game = game,
        viewers = viewers,
        playlistUrl = playlistUrl,
    )

    private fun chatLine(t: Double, user: String = "testuser", msg: String = "hello") =
        LiveChatLine(t = t, user = user, msg = msg)

    /** Replaces server and network: returns preset responses and records the calls. */
    private class FakeLiveApi(private val now: () -> Long) : LiveApi {

        val readyAt = ArrayList<Long>()
        val chatSince = ArrayList<Double>()

        /** Response per call number (0 = first call). */
        var readyHandler: (Int) -> LiveResult<LiveStatus> =
            { LiveResult.Ok(LiveStatus(true, null, "", "", null, null)) }

        var chatHandler: (Double) -> LiveResult<List<LiveChatLine>> = { LiveResult.Ok(emptyList()) }

        override suspend fun ready(key: String): LiveResult<LiveStatus> {
            readyAt.add(now())
            return readyHandler(readyAt.size - 1)
        }

        override suspend fun chat(key: String, since: Double): LiveResult<List<LiveChatLine>> {
            chatSince.add(since)
            return chatHandler(since)
        }

        override fun playlistUrl(key: String): String = "https://example.test/live/$key/stream.m3u8"
    }

    private fun TestScope.newSession(api: LiveApi): LiveSession = LiveSession(
        scope = backgroundScope,
        api = api,
        clock = { testScheduler.currentTime },
    )

    /** Advances virtual time and then runs due tasks exactly at the target time. */
    private fun TestScope.advance(ms: Long) {
        testScheduler.advanceTimeBy(ms)
        testScheduler.runCurrent()
    }

    private fun TestScope.newApi(): FakeLiveApi = FakeLiveApi { testScheduler.currentTime }

    @Test
    fun readyOnFirstCallPlaysPlaylistUrlFromStatus() = runTest {
        val api = newApi()
        api.readyHandler = { LiveResult.Ok(status(ready = true, playlistUrl = PLAYLIST)) }
        val session = newSession(api)

        session.start("testchannel", "Test channel")
        testScheduler.runCurrent()

        assertEquals(LivePhase.Playing(PLAYLIST), session.state.value.phase)
        assertEquals("testchannel", session.state.value.key)
        assertEquals("Test channel", session.state.value.displayName)
        assertEquals(1, api.readyAt.size)
    }

    @Test
    fun readyWithoutPlaylistUrlUsesApiPlaylistUrl() = runTest {
        val api = newApi()
        api.readyHandler = { LiveResult.Ok(status(ready = true, playlistUrl = null)) }
        val session = newSession(api)

        session.start("testchannel", "Test channel")
        testScheduler.runCurrent()

        assertEquals(LivePhase.Playing("https://example.test/live/testchannel/stream.m3u8"), session.state.value.phase)
    }

    @Test
    fun notReadyThenReadyWaitsThenPlays() = runTest {
        val api = newApi()
        api.readyHandler = { call ->
            if (call == 0) {
                LiveResult.Ok(status(ready = false, twitchLive = null))
            } else {
                LiveResult.Ok(status(ready = true, playlistUrl = PLAYLIST))
            }
        }
        val session = newSession(api)

        session.start("testchannel", "Test channel")
        testScheduler.runCurrent()
        assertEquals(LivePhase.Waiting(0), session.state.value.phase)

        advance(400)

        assertEquals(LivePhase.Playing(PLAYLIST), session.state.value.phase)
        assertEquals(2, api.readyAt.size)
    }

    @Test
    fun twitchReportedOfflineAfterTwentySecondsGoesOffline() = runTest {
        val api = newApi()
        api.readyHandler = { LiveResult.Ok(status(ready = false, twitchLive = false)) }
        val session = newSession(api)

        session.start("testchannel", "Test channel")
        advance(21_500)

        assertEquals(LivePhase.Offline, session.state.value.phase)
        assertTrue(api.readyAt.last() >= 20_000L)
    }

    @Test
    fun neverReadyGivesUpAfterNinetySeconds() = runTest {
        val api = newApi()
        api.readyHandler = { LiveResult.Ok(status(ready = false, twitchLive = true)) }
        val session = newSession(api)

        session.start("testchannel", "Test channel")
        advance(95_000)

        assertEquals(LivePhase.GaveUp, session.state.value.phase)
        assertTrue(api.readyAt.last() >= 90_000L)
    }

    @Test
    fun loggedOutOnReadyStopsTheSession() = runTest {
        val api = newApi()
        api.readyHandler = { LiveResult.LoggedOut }
        val session = newSession(api)

        session.start("testchannel", "Test channel")
        advance(10_000)

        assertEquals(LivePhase.LoggedOut, session.state.value.phase)
        assertEquals(1, api.readyAt.size)
    }

    @Test
    fun notFoundOnReadyReportsOffline() = runTest {
        val api = newApi()
        api.readyHandler = { LiveResult.NotFound }
        val session = newSession(api)

        session.start("testchannel", "Test channel")
        advance(10_000)

        assertEquals(LivePhase.Offline, session.state.value.phase)
        assertEquals(1, api.readyAt.size)
    }

    @Test
    fun metadataIsMergedAndEmptyValuesDoNotOverwrite() = runTest {
        val api = newApi()
        api.readyHandler = { call ->
            if (call == 0) {
                LiveResult.Ok(status(ready = true, title = "Title A", game = "Game A", viewers = 42, playlistUrl = PLAYLIST))
            } else {
                LiveResult.Ok(status(ready = true, playlistUrl = PLAYLIST))
            }
        }
        val session = newSession(api)

        session.start("testchannel", "Test channel")
        advance(10_000)

        assertEquals("Title A", session.state.value.title)
        assertEquals("Game A", session.state.value.game)
        assertEquals(42, session.state.value.viewers)
    }

    @Test
    fun chatSinceRisesAndDuplicatesAreDropped() = runTest {
        val api = newApi()
        api.readyHandler = { LiveResult.Ok(status(ready = true, playlistUrl = PLAYLIST)) }
        api.chatHandler = { since ->
            if (since == 0.0) {
                LiveResult.Ok(
                    listOf(
                        chatLine(1.0, msg = "one"),
                        chatLine(2.0, msg = "two"),
                        chatLine(2.0, msg = "two"),
                        chatLine(3.0, msg = "three"),
                    ),
                )
            } else {
                LiveResult.Ok(emptyList())
            }
        }
        val session = newSession(api)

        session.start("testchannel", "Test channel")
        testScheduler.runCurrent()
        assertEquals(3, session.chat.value.size)

        advance(3_000)

        assertEquals(listOf(0.0, 3.0), api.chatSince)
        assertEquals(3, session.chat.value.size)
    }

    @Test
    fun chatKeepsAtMostTwoHundredLines() = runTest {
        val api = newApi()
        api.readyHandler = { LiveResult.Ok(status(ready = true, playlistUrl = PLAYLIST)) }
        api.chatHandler = { since ->
            if (since == 0.0) {
                LiveResult.Ok((1..205).map { chatLine(it.toDouble(), msg = "line $it") })
            } else {
                LiveResult.Ok(emptyList())
            }
        }
        val session = newSession(api)

        session.start("testchannel", "Test channel")
        testScheduler.runCurrent()

        assertEquals(200, session.chat.value.size)
        assertEquals(6.0, session.chat.value.first().t, 0.0)
        assertEquals(205.0, session.chat.value.last().t, 0.0)
    }

    @Test
    fun playerErrorReconnectsWithBackoffThenPlaysAgain() = runTest {
        val api = newApi()
        api.readyHandler = { LiveResult.Ok(status(ready = true, playlistUrl = PLAYLIST)) }
        val session = newSession(api)

        session.start("testchannel", "Test channel")
        testScheduler.runCurrent()
        assertEquals(LivePhase.Playing(PLAYLIST), session.state.value.phase)

        session.onPlayerError()
        assertEquals(LivePhase.Reconnecting(1, 2), session.state.value.phase)

        advance(1_200)

        assertEquals(LivePhase.Playing(PLAYLIST), session.state.value.phase)
        assertEquals(2, api.readyAt.size)
    }

    @Test
    fun eightPlayerErrorsInARowGiveUp() = runTest {
        val api = newApi()
        api.readyHandler = { LiveResult.Ok(status(ready = true, playlistUrl = PLAYLIST)) }
        val session = newSession(api)

        session.start("testchannel", "Test channel")
        testScheduler.runCurrent()

        repeat(7) {
            session.onPlayerError()
            advance(15_000)
            assertEquals(LivePhase.Playing(PLAYLIST), session.state.value.phase)
        }
        session.onPlayerError()

        assertEquals(LivePhase.GaveUp, session.state.value.phase)
    }

    @Test
    fun onPlayingResetsTheErrorCounter() = runTest {
        val api = newApi()
        api.readyHandler = { LiveResult.Ok(status(ready = true, playlistUrl = PLAYLIST)) }
        val session = newSession(api)

        session.start("testchannel", "Test channel")
        testScheduler.runCurrent()

        session.onPlayerError()
        advance(1_200)
        session.onPlayerError()
        assertEquals(LivePhase.Reconnecting(2, 3), session.state.value.phase)
        advance(2_040)

        session.onPlaying()
        session.onPlayerError()

        assertEquals(LivePhase.Reconnecting(1, 2), session.state.value.phase)
    }

    @Test
    fun stopResetsStateAndStopsAllCalls() = runTest {
        val api = newApi()
        api.readyHandler = { LiveResult.Ok(status(ready = true, playlistUrl = PLAYLIST)) }
        val session = newSession(api)

        session.start("testchannel", "Test channel")
        testScheduler.runCurrent()
        advance(10_000)
        val readyCalls = api.readyAt.size
        val chatCalls = api.chatSince.size

        session.stop()

        assertEquals(LiveUiState(), session.state.value)
        assertTrue(session.chat.value.isEmpty())

        advance(60_000)

        assertEquals(readyCalls, api.readyAt.size)
        assertEquals(chatCalls, api.chatSince.size)
    }

    @Test
    fun keepAliveAsksReadyEveryTenSecondsWhilePlaying() = runTest {
        val api = newApi()
        api.readyHandler = { LiveResult.Ok(status(ready = true, playlistUrl = PLAYLIST)) }
        val session = newSession(api)

        session.start("testchannel", "Test channel")
        testScheduler.runCurrent()
        advance(10_000)
        advance(10_000)

        assertEquals(LivePhase.Playing(PLAYLIST), session.state.value.phase)
        assertEquals(listOf(0L, 10_000L, 20_000L), api.readyAt)
    }

    @Test
    fun pausedPlaybackInBackgroundStopsPollsAndResumeRestartsThem() = runTest {
        val api = newApi()
        api.readyHandler = { LiveResult.Ok(status(ready = true, playlistUrl = PLAYLIST)) }
        val session = newSession(api)

        session.start("testchannel", "Test channel")
        testScheduler.runCurrent()
        advance(10_000)
        assertEquals(2, api.readyAt.size)
        val chatCalls = api.chatSince.size

        // Paused and in the background: keep-alive and chat are completely idle.
        session.setPollConditions(playbackRunning = false, foreground = false)
        advance(60_000)
        assertEquals(2, api.readyAt.size)
        assertEquals(chatCalls, api.chatSince.size)

        // Visible again (still paused): chat immediately, keep-alive after ten seconds.
        session.setPollConditions(playbackRunning = false, foreground = true)
        testScheduler.runCurrent()
        assertEquals(chatCalls + 1, api.chatSince.size)
        advance(10_000)
        assertEquals(3, api.readyAt.size)
    }

    @Test
    fun runningPlaybackInBackgroundKeepsTheStreamAliveButRestsTheChat() = runTest {
        val api = newApi()
        api.readyHandler = { LiveResult.Ok(status(ready = true, playlistUrl = PLAYLIST)) }
        val session = newSession(api)

        session.start("testchannel", "Test channel")
        testScheduler.runCurrent()
        val chatCalls = api.chatSince.size

        session.setPollConditions(playbackRunning = true, foreground = false)
        advance(20_000)
        assertEquals(3, api.readyAt.size)
        assertEquals(chatCalls, api.chatSince.size)

        session.setPollConditions(playbackRunning = true, foreground = true)
        testScheduler.runCurrent()
        assertEquals(chatCalls + 1, api.chatSince.size)
    }

    @Test
    fun channelSwitchRestartsPollsAfterBackgroundPause() = runTest {
        val api = newApi()
        api.readyHandler = { LiveResult.Ok(status(ready = true, playlistUrl = PLAYLIST)) }
        val session = newSession(api)

        session.start("testchannel", "Test channel")
        testScheduler.runCurrent()
        session.setPollConditions(playbackRunning = false, foreground = false)

        // Channel change: start() assumes running, visible playback again.
        session.start("another", "Another")
        testScheduler.runCurrent()
        advance(10_000)

        assertEquals(LivePhase.Playing(PLAYLIST), session.state.value.phase)
        // One ready when the second channel starts, one keep-alive after ten seconds.
        assertEquals(3, api.readyAt.size)
    }

    private companion object {
        const val PLAYLIST = "https://example.test/live/testchannel/index.m3u8"
    }
}
