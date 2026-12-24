package io.github.blackwellcode.streamvault

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.TwitchApi
import io.github.blackwellcode.streamvault.data.TwitchCategory
import io.github.blackwellcode.streamvault.data.TwitchChannel
import io.github.blackwellcode.streamvault.data.TwitchPage
import io.github.blackwellcode.streamvault.data.TwitchResult
import io.github.blackwellcode.streamvault.data.TwitchSearch
import io.github.blackwellcode.streamvault.data.TwitchStream

/** JVM tests for the favorites list ([favoriteLiveChannels]) and reloading the watchlist ([TwitchBrowserModel.reloadPins]). */
@OptIn(ExperimentalCoroutinesApi::class)
class FavoriteLiveTest {

    private fun fav(
        login: String,
        live: Boolean,
        displayName: String = login,
        title: String = "",
        game: String = "",
        viewers: Int? = null,
        avatar: String? = null,
    ) = TwitchChannel(
        login = login,
        displayName = displayName,
        live = live,
        title = title,
        gameName = game,
        viewers = viewers,
        avatarUrl = avatar,
    )

    private fun serverChannel(name: String, live: Boolean, avatar: String? = null, vodCount: Int = 0) = Channel(
        name = name,
        displayName = name,
        avatarUrl = avatar,
        live = live,
        vodCount = vodCount,
        latestTs = 0L,
    )

    @Test
    fun onlyLiveFavoritesAreReturned() {
        val result = favoriteLiveChannels(null, listOf(fav("alpha", live = true), fav("beta", live = false)))
        assertEquals(listOf("alpha"), result.map { it.name })
    }

    @Test
    fun favoriteAlreadyLiveOnServerIsOmitted() {
        // Server channel "X" (upper case) is the favorite "x" (lower case) and is already live.
        val server = listOf(serverChannel("X", live = true))
        val result = favoriteLiveChannels(server, listOf(fav("x", live = true)))
        assertTrue(result.isEmpty())
    }

    @Test
    fun offlineServerChannelBecomesLiveCopyKeepingName() {
        val server = listOf(serverChannel("Sample", live = false, avatar = "srv.png", vodCount = 3))
        val favorite = fav(
            login = "sample",
            live = true,
            displayName = "Sample Display",
            title = "Title",
            game = "Game",
            viewers = 42,
            avatar = "fav.png",
        )
        val result = favoriteLiveChannels(server, listOf(favorite))
        assertEquals(1, result.size)
        val c = result.single()
        assertEquals("Sample", c.name)
        assertTrue(c.live)
        assertTrue(c.twitchLive)
        assertEquals(42, c.viewers)
        assertEquals("Title", c.twitchTitle)
        assertEquals("Game", c.twitchGame)
        assertEquals(3, c.vodCount)
        assertEquals("srv.png", c.avatarUrl)
        assertFalse(c.foreign)
    }

    @Test
    fun foreignFavoriteGetsLoginAsNameAndItsAvatar() {
        val favorite = fav(
            login = "foreign",
            live = true,
            displayName = "Foreign Display",
            title = "Hello",
            game = "Games",
            viewers = 7,
            avatar = "av.png",
        )
        val result = favoriteLiveChannels(listOf(serverChannel("other", live = true)), listOf(favorite))
        assertEquals(1, result.size)
        val c = result.single()
        assertEquals("foreign", c.name)
        assertEquals("av.png", c.avatarUrl)
        assertTrue(c.foreign)
        assertTrue(c.live)
        assertTrue(c.twitchLive)
        assertEquals(7, c.viewers)
        assertEquals("Hello", c.twitchTitle)
        assertEquals("Games", c.twitchGame)
    }

    @Test
    fun nullServerWorksAndGivesForeignChannels() {
        val result = favoriteLiveChannels(null, listOf(fav("solo", live = true)))
        assertEquals(1, result.size)
        assertEquals("solo", result.single().name)
        assertTrue(result.single().foreign)
        assertNull(result.single().avatarUrl)
    }

    @Test
    fun duplicateLoginsAppearOnlyOnce() {
        val favorites = listOf(fav("dup", live = true, viewers = 1), fav("dup", live = true, viewers = 2))
        val result = favoriteLiveChannels(null, favorites)
        assertEquals(listOf("dup"), result.map { it.name })
    }

    @Test
    fun emptyFavoritesGiveEmptyResult() {
        assertTrue(favoriteLiveChannels(listOf(serverChannel("a", live = true)), emptyList()).isEmpty())
    }

    @Test
    fun reloadPinsFetchesAgainAndTakesNewLiveState() = runTest {
        val api = FakePinsApi()
        val model = TwitchBrowserModel(api, CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        assertTrue(model.state.value.pins.items.isEmpty())

        api.pins = listOf(fav("a", live = true))
        model.reloadPins()
        testScheduler.advanceUntilIdle()
        assertEquals(1, api.calls)
        assertEquals(listOf("a"), model.state.value.pins.items.map { it.login })
        assertTrue(model.state.value.pins.items.single().live)
        assertTrue(model.state.value.pins.loaded)

        api.pins = listOf(fav("a", live = false))
        model.reloadPins()
        testScheduler.advanceUntilIdle()
        assertEquals(2, api.calls)
        assertFalse(model.state.value.pins.items.single().live)
    }

    private class FakePinsApi : TwitchApi {
        var pins: List<TwitchChannel> = emptyList()
        var calls = 0

        override suspend fun twitchPins(): TwitchResult<List<TwitchChannel>> {
            calls++
            return TwitchResult.Ok(pins)
        }

        override suspend fun twitchStreams(
            gameId: String?,
            language: String?,
            after: String?,
        ): TwitchResult<TwitchPage<TwitchStream>> = TwitchResult.Ok(TwitchPage(emptyList(), null))

        override suspend fun twitchCategories(
            query: String?,
            after: String?,
        ): TwitchResult<TwitchPage<TwitchCategory>> = TwitchResult.Ok(TwitchPage(emptyList(), null))

        override suspend fun twitchSearch(query: String): TwitchResult<TwitchSearch> =
            TwitchResult.Ok(TwitchSearch(emptyList(), emptyList()))

        override suspend fun setTwitchPin(login: String, pinned: Boolean): TwitchResult<Unit> = TwitchResult.Ok(Unit)
    }
}
