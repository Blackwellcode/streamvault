package io.github.blackwellcode.streamvault.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import io.github.blackwellcode.streamvault.data.Channel

class PlayerHeaderChannelTest {

    @Test
    fun existingChannelIsKept() {
        val channel = Channel(
            name = "pixelharbor", displayName = "Pixelharbor", avatarUrl = "https://example.invalid/a.png",
            live = true, vodCount = 3, latestTs = 7L,
        )
        assertEquals(channel, playerHeaderChannel(channel, "vod-channel"))
    }

    @Test
    fun missingChannelFallsBackToVodChannelName() {
        val fallback = playerHeaderChannel(null, "sample_channel")
        assertEquals("sample_channel", fallback.name)
        assertEquals("sample_channel", fallback.displayName)
        assertNull(fallback.avatarUrl)
        assertFalse(fallback.live)
        assertEquals(0, fallback.vodCount)
        assertEquals(0L, fallback.latestTs)
    }
}
