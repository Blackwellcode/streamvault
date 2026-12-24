package io.github.blackwellcode.streamvault.live

import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.blackwellcode.streamvault.data.Channel

/** Tap on a live alert: open, wait, or dismiss. */
class LiveTapTest {

    private val anna = Channel("Anna", "Anna", null, live = true, vodCount = 1, latestTs = 0L, twitchLogin = "anna")

    private fun act(
        login: String = "anna",
        channels: List<Channel>? = listOf(anna),
        loadFailed: Boolean = false,
        wanted: Set<String> = setOf("dora"),
        playing: String? = null,
        age: Long = 0,
    ) = liveTapAction(LiveTap(login, 5_000), channels, loadFailed, wanted, playing, 5_000 + age)

    @Test
    fun opensOwnAndWantedChannelsOnly() {
        assertEquals(LiveTapAction.Open(anna), act())
        assertEquals(LiveTapAction.Open(null), act("dora"))
        assertEquals(LiveTapAction.Drop, act("foreign"))
    }

    @Test
    fun waitsForChannelListEvenAfterLoadError() {
        assertEquals(LiveTapAction.Wait, act(channels = null))
        assertEquals(LiveTapAction.Wait, act("dora", channels = null))
        assertEquals(LiveTapAction.Wait, act(channels = null, loadFailed = true))
        assertEquals("pinned channels do not need the list", LiveTapAction.Open(null), act("dora", channels = null, loadFailed = true))
    }

    @Test
    fun oldTapExpires() {
        assertEquals(LiveTapAction.Open(anna), act(age = LIVE_TAP_MAX_AGE_MS))
        assertEquals(LiveTapAction.Drop, act(age = LIVE_TAP_MAX_AGE_MS + 1))
        assertEquals(LiveTapAction.Drop, act(channels = null, age = LIVE_TAP_MAX_AGE_MS + 1))
    }

    @Test
    fun runningChannelIsLeftAloneOthersAreReplaced() {
        assertEquals(LiveTapAction.Drop, act(playing = "Anna"))
        assertEquals(LiveTapAction.Open(anna), act(playing = "dora"))
    }
}
