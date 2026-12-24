package io.github.blackwellcode.streamvault.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.TwitchChannel

class FavoritesTest {
    private fun own(name: String, live: Boolean = false, twitch: String? = null) =
        Channel(name, name, null, live = live, vodCount = 1, latestTs = 0L, twitchLogin = twitch)

    private fun pin(login: String, live: Boolean = false) =
        TwitchChannel(login, login.replaceFirstChar(Char::uppercase), live, "Title", "Game", 3)

    @Test
    fun loginFromNameAndUrl() {
        listOf("Anna_1", " @anna_1 ", "https://www.twitch.tv/Anna_1", "m.twitch.tv/anna_1/videos", "twitch.tv/anna_1?x=1").forEach {
            assertEquals(it, "anna_1", parseTwitchLogin(it))
        }
    }

    @Test
    fun notChannels() {
        listOf("", "ab", "a b c", "anna-1", "twitch.tv/directory", "anna_youtube", "https://example.org/anna", "x".repeat(26)).forEach {
            assertNull(it, parseTwitchLogin(it))
        }
    }

    @Test
    fun youtubeChannelHasNoMenu() {
        assertNull(streamChannel(own("anna_youtube")))
        assertEquals("berta", streamChannel(own("Archive", twitch = "Berta"))?.login)
    }

    @Test
    fun liveOnlyOnce() {
        val server = listOf(own("anna", live = true), own("Archive", twitch = "berta"))
        val found = favoriteLiveChannels(server, listOf(pin("anna", true), pin("berta", true), pin("carl", true), pin("dora")))
        assertEquals(listOf("Archive", "carl"), found.map { it.name })
        assertFalse(found[0].foreign)
        assertTrue(found[0].live && found[0].twitchLive)
        assertEquals("Game", found[0].twitchGame)
        assertTrue(found[1].foreign && found[1].live)
    }

    @Test
    fun stripShowsLiveFirstAndEveryChannelOnce() {
        val rail = favoriteStreamers(
            listOf(own("anna"), own("Archive", twitch = "berta")),
            listOf(pin("zora"), pin("berta", true), pin("carl", true), pin("anna"), pin("emil")),
        )
        assertEquals(listOf("Archive", "carl", "anna", "emil", "zora"), rail.map { it.name })
        assertEquals(listOf(false, true, false, true, true), rail.map { it.foreign })
    }

    @Test
    fun stripWithoutFavoritesAsBefore() {
        assertEquals(listOf("berta", "anna"), favoriteStreamers(listOf(own("anna"), own("berta", live = true)), emptyList()).map { it.name })
        assertTrue(favoriteStreamers(null, emptyList()).isEmpty())
    }

    private fun kinds(state: FavoriteState) = favoriteActions(state).map { it.kind }

    @Test
    fun menuForFavoriteAndExternalChannel() {
        assertEquals(
            listOf(FavoriteKind.Add, FavoriteKind.Notify, FavoriteKind.Record),
            kinds(FavoriteState(pinned = false, notify = false, recorded = false)),
        )
        val pinned = favoriteActions(FavoriteState(pinned = true, notify = true, recorded = true))
        assertEquals(
            listOf("Stop notifying", "Stop recording", "Remove from favorites"),
            pinned.map { it.label },
        )
    }

    @Test
    fun nonAdminsGetNoMenuAtAll() {
        val state = FavoriteState(pinned = false, notify = true, recorded = false, admin = false, own = true)
        assertTrue(favoriteActions(state).isEmpty())
        assertTrue(favoriteActions(state.copy(own = false)).isEmpty())
        assertTrue(favoriteActions(state.copy(pinsLoaded = false, sourcesLoaded = false)).isEmpty())
    }

    @Test
    fun unloadedStateCannotBeToggled() {
        val state = FavoriteState(pinned = false, notify = false, recorded = false, pinsLoaded = false, pinsLoading = true, sourcesLoaded = false)
        val actions = favoriteActions(state)
        assertEquals(listOf(FavoriteKind.ReloadPins, FavoriteKind.ReloadSources), actions.map { it.kind })
        assertEquals(listOf(false, true), actions.map { it.enabled })
        assertFalse(favoriteActions(FavoriteState(pinned = true, notify = false, recorded = false, busy = true)).first { it.kind == FavoriteKind.Record }.enabled)
        assertFalse(favoriteActions(FavoriteState(pinned = true, notify = true, recorded = false, alertsEnabled = false)).first().enabled)
    }

    @Test
    fun clipFilterExpiresWithTheChannel() {
        assertEquals("anna", effectiveClipFilter("anna", listOf("anna", "berta")))
        assertNull(effectiveClipFilter("carl", listOf("anna")))
        assertNull(effectiveClipFilter(null, listOf("anna")))
    }
}
