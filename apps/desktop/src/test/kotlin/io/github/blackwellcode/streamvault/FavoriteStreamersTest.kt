package io.github.blackwellcode.streamvault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.TwitchChannel

/** "My streamers": own channels plus all favorites. */
class FavoriteStreamersTest {
    private fun own(name: String, live: Boolean = false, login: String? = name) =
        Channel(name, name.replaceFirstChar { it.uppercase() }, null, live = live, vodCount = 1, latestTs = 0L, twitchLogin = login)

    private fun fav(login: String, live: Boolean = false) =
        TwitchChannel(login, login.uppercase(), live = live, title = "T", gameName = "G", viewers = 5, avatarUrl = "https://example.com/$login.png")

    @Test fun `without favorites the own channels stay unchanged`() {
        val server = listOf(own("a"), own("b", live = true))
        assertEquals(server, favoriteStreamers(server, emptyList()))
    }

    @Test fun `an offline favorite without an own channel is added as a foreign channel`() {
        val result = favoriteStreamers(listOf(own("a")), listOf(fav("x")))
        assertEquals(listOf("a", "x"), result.map { it.name })
        val x = result[1]
        assertTrue(x.foreign)
        assertFalse(x.live)
        assertEquals("x", x.liveKey)
        assertEquals("https://example.com/x.png", x.avatarUrl)
    }

    @Test fun `a live favorite turns the own offline channel live instead of duplicating it`() {
        val result = favoriteStreamers(listOf(own("a"), own("b")), listOf(fav("b", live = true)))
        assertEquals(listOf("a", "b"), result.map { it.name })
        assertTrue(result[1].live)
        assertFalse(result[1].foreign)
    }

    @Test fun `a favorite is recognized by its login if the channel is named differently`() {
        val result = favoriteStreamers(listOf(own("archive", login = "x")), listOf(fav("X")))
        assertEquals(listOf("archive"), result.map { it.name })
    }

    @Test fun `a live foreign favorite comes after the own channels`() {
        val result = favoriteStreamers(listOf(own("a")), listOf(fav("y", live = true), fav("y", live = true)))
        assertEquals(listOf("a", "y"), result.map { it.name })
        assertTrue(result[1].live && result[1].foreign)
    }

    @Test fun `a channel list that is not loaded yet shows only favorites`() {
        assertEquals(listOf("x"), favoriteStreamers(null, listOf(fav("x"))).map { it.name })
    }
}
