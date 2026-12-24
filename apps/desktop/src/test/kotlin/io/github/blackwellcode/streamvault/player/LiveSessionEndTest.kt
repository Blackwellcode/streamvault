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
 * Streams ending via the player: the end of the playlist can also be an interruption on the server,
 * so the session reconnects and reports offline only after the server says so.
 */
class LiveSessionEndTest {

    private class ReadyApi : LiveApi {
        var ready = true
        var twitchLive: Boolean? = null
        var chatCalls = 0
        override suspend fun ready(key: String): LiveResult<LiveStatus> =
            LiveResult.Ok(LiveStatus(ready, twitchLive, "", "", null, "https://example.test/live/$key.m3u8"))

        override suspend fun chat(key: String, since: Double): LiveResult<List<LiveChatLine>> {
            chatCalls++
            return LiveResult.Ok(emptyList())
        }

        override fun playlistUrl(key: String): String = "https://example.test/live/$key.m3u8"
    }

    private fun TestScope.newSession(api: LiveApi) = LiveSession(
        scope = backgroundScope,
        api = api,
        clock = { testScheduler.currentTime },
    )

    @Test
    fun refusedChannelShowsTheReasonAndStopsAsking() = runTest {
        for ((answer, tooMany) in listOf(LiveResult.TooManyLive to true, LiveResult.Forbidden to false)) {
            var asked = 0
            val api = object : LiveApi by ReadyApi() {
                override suspend fun ready(key: String): LiveResult<LiveStatus> = answer.also { asked++ }
            }
            val session = newSession(api)
            session.start("demo_channel", "Demo")
            testScheduler.runCurrent()
            assertEquals(LivePhase.Refused(tooMany), session.state.value.phase)
            val before = asked
            advance(120_000)
            assertEquals("$answer", before, asked)
            assertEquals(LivePhase.Refused(tooMany), session.state.value.phase)
        }
    }

    private fun TestScope.advance(ms: Long) {
        testScheduler.advanceTimeBy(ms)
        testScheduler.runCurrent()
    }

    @Test
    fun streamEndedAndChannelNoLongerLiveGoesOffline() = runTest {
        val api = ReadyApi()
        val session = newSession(api)
        session.start("testchannel", "Test channel")
        testScheduler.runCurrent()
        assertEquals(LivePhase.Playing("https://example.test/live/testchannel.m3u8"), session.state.value.phase)

        api.ready = false
        api.twitchLive = false
        session.onStreamEnded()
        advance(30_000)

        assertEquals(LivePhase.Offline, session.state.value.phase)
    }

    /** The source delivers nothing for a while and the server needs more than 30 s to rebuild the stream. */
    @Test
    fun interruptedStreamPlaysAgainWhenTheServerIsBack() = runTest {
        val api = ReadyApi().apply { twitchLive = true }
        val session = newSession(api)
        session.start("testchannel", "Test channel")
        testScheduler.runCurrent()

        api.ready = false
        session.onStreamEnded()
        assertTrue(session.state.value.phase is LivePhase.Reconnecting)
        val chatBefore = api.chatCalls
        advance(40_000)
        assertTrue(session.state.value.phase is LivePhase.Waiting)
        assertTrue("Chat keeps running during the interruption", api.chatCalls > chatBefore + 10)

        api.ready = true
        advance(5_000)
        assertEquals(LivePhase.Playing("https://example.test/live/testchannel.m3u8"), session.state.value.phase)
    }

    @Test
    fun streamThatKeepsEndingGivesUp() = runTest {
        val session = newSession(ReadyApi())
        session.start("testchannel", "Test channel")
        testScheduler.runCurrent()

        repeat(7) {
            session.onStreamEnded()
            advance(15_000)
            assertEquals(LivePhase.Playing("https://example.test/live/testchannel.m3u8"), session.state.value.phase)
        }
        session.onStreamEnded()

        assertEquals(LivePhase.GaveUp, session.state.value.phase)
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
