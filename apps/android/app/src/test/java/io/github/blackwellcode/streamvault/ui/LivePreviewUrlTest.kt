package io.github.blackwellcode.streamvault.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import io.github.blackwellcode.streamvault.data.Channel

class LivePreviewUrlTest {

    private fun channel(name: String, twitchLive: Boolean = true, twitchLogin: String? = null) = Channel(
        name = name,
        displayName = name,
        avatarUrl = null,
        bannerUrl = null,
        live = true,
        vodCount = 0,
        latestTs = 0L,
        twitchLive = twitchLive,
        twitchLogin = twitchLogin,
    )

    @Test
    fun buildsPreviewUrlFromLoginWithBucket() {
        assertEquals(
            "https://static-cdn.jtvnw.net/previews-ttv/live_user_testchannel-640x360.jpg?b=7",
            livePreviewUrl(channel("display", twitchLogin = " TestChannel "), 7),
        )
    }

    @Test
    fun fallsBackToChannelName() {
        assertEquals(
            "https://static-cdn.jtvnw.net/previews-ttv/live_user_samplechannel_2-640x360.jpg?b=1",
            livePreviewUrl(channel("SampleChannel_2"), 1),
        )
    }

    @Test
    fun noPreviewWhenNotLiveOnTwitch() {
        assertNull(livePreviewUrl(channel("testchannel", twitchLive = false), 1))
    }

    @Test
    fun rejectsLoginsWithUnsafeCharacters() {
        assertNull(livePreviewUrl(channel("x", twitchLogin = "../evil"), 1))
        assertNull(livePreviewUrl(channel("x", twitchLogin = "a b"), 1))
        assertNull(livePreviewUrl(channel("x", twitchLogin = "   "), 1))
    }
}
