package io.github.blackwellcode.streamvault

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.data.TwitchApi
import io.github.blackwellcode.streamvault.data.TwitchCategory
import io.github.blackwellcode.streamvault.data.TwitchChannel
import io.github.blackwellcode.streamvault.data.TwitchError
import io.github.blackwellcode.streamvault.data.TwitchPage
import io.github.blackwellcode.streamvault.data.TwitchResult
import io.github.blackwellcode.streamvault.data.TwitchSearch
import io.github.blackwellcode.streamvault.data.TwitchStream

/** JVM tests for [TwitchBrowserModel] with a fake API whose responses are controlled by the test. */
@OptIn(ExperimentalCoroutinesApi::class)
class TwitchBrowserModelTest {

    private fun stream(login: String) = TwitchStream(
        login = login,
        displayName = login,
        title = "",
        gameName = "",
        viewers = null,
        thumbnailUrl = null,
    )

    private fun channel(login: String) = TwitchChannel(
        login = login,
        displayName = login,
        live = false,
        title = "",
        gameName = "",
        viewers = null,
    )

    private fun category(id: String) = TwitchCategory(id = id, name = "Category $id", boxArtUrl = null)

    /**
     * Dedicated scope on the test scheduler: in this coroutines version [TestScope.backgroundScope]
     * does not run tasks on `advanceUntilIdle`, leaving all loads unstarted.
     * Unconfined starts immediately and resumes directly after responses.
     */
    private fun TestScope.newModel(
        api: FakeTwitchApi,
        language: String = "",
        onLanguage: (String) -> Unit = {},
    ) = TwitchBrowserModel(api, CoroutineScope(UnconfinedTestDispatcher(testScheduler)), language, onLanguage)

    // ---- Open, tabs, close -----------------------------------------------------------------

    @Test
    fun openLoadsLiveAndPinsButNotTwice() = runTest {
        val api = FakeTwitchApi()
        val model = newModel(api)
        val streams = api.nextStreams()
        val pins = api.nextPins()

        model.open()
        testScheduler.advanceUntilIdle()
        assertTrue(model.state.value.open)
        assertEquals(1, api.streamCalls.size)
        assertEquals(1, api.pinsCalls)

        streams.complete(TwitchResult.Ok(TwitchPage(listOf(stream("a")), "c1")))
        pins.complete(TwitchResult.Ok(listOf(channel("p"))))
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("a"), model.state.value.streams.items.map { it.login })
        assertEquals("c1", model.state.value.streams.cursor)
        assertEquals(setOf("p"), model.state.value.pinned)
        assertTrue(model.state.value.streams.loaded)
        assertTrue(model.state.value.pins.loaded)

        // Second open: Live is loaded, the watchlist is still fetched again.
        api.nextPins().complete(TwitchResult.Ok(listOf(channel("p"))))
        model.open()
        testScheduler.advanceUntilIdle()
        assertEquals(1, api.streamCalls.size)
        assertEquals(2, api.pinsCalls)
    }

    @Test
    fun selectTabLoadsMissingListOnceAndPinnedAlways() = runTest {
        val api = FakeTwitchApi()
        val model = newModel(api)
        api.nextCategories().complete(TwitchResult.Ok(TwitchPage(listOf(category("1")), null)))

        model.selectTab(TwitchTab.Categories)
        testScheduler.advanceUntilIdle()
        assertEquals(1, api.categoryCalls.size)
        model.selectTab(TwitchTab.Categories)
        testScheduler.advanceUntilIdle()
        assertEquals(1, api.categoryCalls.size)

        api.nextPins().complete(TwitchResult.Ok(emptyList()))
        model.selectTab(TwitchTab.Pinned)
        testScheduler.advanceUntilIdle()
        api.nextPins().complete(TwitchResult.Ok(emptyList()))
        model.selectTab(TwitchTab.Pinned)
        testScheduler.advanceUntilIdle()
        assertEquals(2, api.pinsCalls)
    }

    @Test
    fun selectTabReloadsAfterError() = runTest {
        val api = FakeTwitchApi()
        val model = newModel(api)
        api.nextStreams().complete(TwitchResult.Failed(TwitchError.RateLimited))

        model.selectTab(TwitchTab.Live)
        testScheduler.advanceUntilIdle()
        assertEquals(TwitchError.RateLimited, model.state.value.streams.error)

        api.nextStreams().complete(TwitchResult.Ok(TwitchPage(listOf(stream("a")), null)))
        model.selectTab(TwitchTab.Live)
        testScheduler.advanceUntilIdle()
        assertEquals(2, api.streamCalls.size)
        assertNull(model.state.value.streams.error)
    }

    @Test
    fun backClosesCategoryThenSearchThenBrowser() = runTest {
        val api = FakeTwitchApi()
        val model = newModel(api)
        model.open()
        testScheduler.advanceUntilIdle()

        model.openCategory(category("42"))
        testScheduler.advanceUntilIdle()
        assertNotNull(model.state.value.category)
        model.back()
        assertNull(model.state.value.category)
        assertTrue(model.state.value.open)

        model.openSearch()
        assertTrue(model.state.value.searchOpen)
        model.back()
        assertFalse(model.state.value.searchOpen)
        assertTrue(model.state.value.open)

        model.back()
        assertFalse(model.state.value.open)
    }

    @Test
    fun closeResetsNavigationButKeepsLists() = runTest {
        val api = FakeTwitchApi()
        val model = newModel(api)
        api.nextStreams().complete(TwitchResult.Ok(TwitchPage(listOf(stream("a")), "c1")))
        model.open()
        testScheduler.advanceUntilIdle()

        model.openCategory(category("42"))
        model.openSearch()
        model.setQuery("ab")
        model.close()

        val s = model.state.value
        assertFalse(s.open)
        assertNull(s.category)
        assertFalse(s.searchOpen)
        assertEquals("", s.query)
        assertNull(s.search)
        assertFalse(s.searching)
        assertEquals(listOf("a"), s.streams.items.map { it.login })
        assertTrue(s.streams.loaded)
    }

    @Test
    fun resetCancelsRunningLoadAndKeepsLanguage() = runTest {
        val api = FakeTwitchApi()
        val model = newModel(api, language = "de")
        val pending = api.nextStreams()
        model.open()
        testScheduler.advanceUntilIdle()
        assertTrue(model.state.value.streams.loading)

        model.reset()
        assertEquals(TwitchUiState(language = "de"), model.state.value)

        // The cancelled response must no longer change the state.
        pending.complete(TwitchResult.Ok(TwitchPage(listOf(stream("x")), null)))
        testScheduler.advanceUntilIdle()
        assertTrue(model.state.value.streams.items.isEmpty())
        assertFalse(model.state.value.streams.loading)
    }

    // ---- Language and category --------------------------------------------------------------

    @Test
    fun setLanguageStoresReloadsStreamsAndCategoryStreams() = runTest {
        val api = FakeTwitchApi()
        var saved: String? = null
        val model = newModel(api, onLanguage = { saved = it })
        model.open()
        testScheduler.advanceUntilIdle()
        model.openCategory(category("7"))
        testScheduler.advanceUntilIdle()
        assertEquals(Triple("7", null, null), api.streamCalls.last())

        val streams = api.nextStreams()
        val categoryStreams = api.nextStreams()
        model.setLanguage("de")
        testScheduler.advanceUntilIdle()

        assertEquals("de", saved)
        assertEquals("de", model.state.value.language)
        // open (streams without language), openCategory, then streams and category with "de".
        assertEquals(4, api.streamCalls.size)
        assertEquals(listOf(Triple(null, "de", null), Triple("7", "de", null)), api.streamCalls.takeLast(2))

        streams.complete(TwitchResult.Ok(TwitchPage(listOf(stream("a")), null)))
        categoryStreams.complete(TwitchResult.Ok(TwitchPage(listOf(stream("b")), null)))
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("a"), model.state.value.streams.items.map { it.login })
        assertEquals(listOf("b"), model.state.value.categoryStreams.items.map { it.login })
    }

    @Test
    fun emptyLanguageIsSentAsNull() = runTest {
        val api = FakeTwitchApi()
        val model = newModel(api)
        model.open()
        testScheduler.advanceUntilIdle()
        model.openCategory(category("9"))
        testScheduler.advanceUntilIdle()
        assertEquals(Triple("9", null, null), api.streamCalls.last())
    }

    // ---- Load, load more, and retry ---------------------------------------------------------

    @Test
    fun refreshKeepsOldItemsWhileLoadingAndOnError() = runTest {
        val api = FakeTwitchApi()
        val model = newModel(api)
        api.nextStreams().complete(TwitchResult.Ok(TwitchPage(listOf(stream("a")), "c1")))
        model.open()
        testScheduler.advanceUntilIdle()

        val reload = api.nextStreams()
        model.refresh()
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("a"), model.state.value.streams.items.map { it.login })
        assertTrue(model.state.value.streams.loading)

        reload.complete(TwitchResult.Failed(TwitchError.Unavailable))
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("a"), model.state.value.streams.items.map { it.login })
        assertEquals(TwitchError.Unavailable, model.state.value.streams.error)
        assertFalse(model.state.value.streams.loading)

        val again = api.nextStreams()
        model.refresh()
        testScheduler.advanceUntilIdle()
        again.complete(TwitchResult.Ok(TwitchPage(listOf(stream("b")), null)))
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("b"), model.state.value.streams.items.map { it.login })
        assertNull(model.state.value.streams.error)
        assertNull(model.state.value.streams.cursor)
    }

    @Test
    fun refreshPrefersCategoryOverTab() = runTest {
        val api = FakeTwitchApi()
        val model = newModel(api)
        api.nextStreams().complete(TwitchResult.Ok(TwitchPage(listOf(stream("a")), null)))
        model.open()
        testScheduler.advanceUntilIdle()
        model.openCategory(category("42"))
        testScheduler.advanceUntilIdle()

        val before = api.streamCalls.size
        api.nextStreams().complete(TwitchResult.Ok(TwitchPage(listOf(stream("b")), null)))
        model.refresh()
        testScheduler.advanceUntilIdle()

        assertEquals(before + 1, api.streamCalls.size)
        assertEquals(Triple("42", null, null), api.streamCalls.last())
        assertEquals(listOf("b"), model.state.value.categoryStreams.items.map { it.login })
        assertEquals(listOf("a"), model.state.value.streams.items.map { it.login })
    }

    @Test
    fun loadMoreAppendsWithoutDuplicates() = runTest {
        val api = FakeTwitchApi()
        val model = newModel(api)
        api.nextStreams().complete(TwitchResult.Ok(TwitchPage(listOf(stream("a"), stream("b")), "c1")))
        model.open()
        testScheduler.advanceUntilIdle()

        val more = api.nextStreams()
        model.loadMore()
        testScheduler.advanceUntilIdle()
        assertEquals("c1", api.streamCalls.last().third)

        more.complete(TwitchResult.Ok(TwitchPage(listOf(stream("b"), stream("c")), "c2")))
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("a", "b", "c"), model.state.value.streams.items.map { it.login })
        assertEquals("c2", model.state.value.streams.cursor)
    }

    @Test
    fun loadMoreStopsWhenNothingNewKeepsCursor() = runTest {
        val api = FakeTwitchApi()
        val model = newModel(api)
        api.nextStreams().complete(TwitchResult.Ok(TwitchPage(listOf(stream("a")), "c1")))
        model.open()
        testScheduler.advanceUntilIdle()

        val more = api.nextStreams()
        model.loadMore()
        testScheduler.advanceUntilIdle()
        more.complete(TwitchResult.Ok(TwitchPage(listOf(stream("a")), "c1")))
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("a"), model.state.value.streams.items.map { it.login })
        assertNull(model.state.value.streams.cursor)
    }

    @Test
    fun loadMoreIgnoresMissingCursorAndLoadingList() = runTest {
        val api = FakeTwitchApi()
        val model = newModel(api)
        api.nextStreams().complete(TwitchResult.Ok(TwitchPage(listOf(stream("a")), null)))
        model.open()
        testScheduler.advanceUntilIdle()
        model.loadMore()
        testScheduler.advanceUntilIdle()
        assertEquals(1, api.streamCalls.size)
    }

    @Test
    fun retryAfterAppendErrorLoadsSamePage() = runTest {
        val api = FakeTwitchApi()
        val model = newModel(api)
        api.nextStreams().complete(TwitchResult.Ok(TwitchPage(listOf(stream("a")), "c1")))
        model.open()
        testScheduler.advanceUntilIdle()

        val more = api.nextStreams()
        model.loadMore()
        testScheduler.advanceUntilIdle()
        more.complete(TwitchResult.Failed(TwitchError.Network))
        testScheduler.advanceUntilIdle()
        assertEquals(TwitchError.Network, model.state.value.streams.error)

        val retry = api.nextStreams()
        model.retry()
        testScheduler.advanceUntilIdle()
        assertEquals("c1", api.streamCalls.last().third)
        retry.complete(TwitchResult.Ok(TwitchPage(listOf(stream("b")), "c2")))
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("a", "b"), model.state.value.streams.items.map { it.login })
        assertNull(model.state.value.streams.error)
    }

    @Test
    fun retryWithoutAppendErrorLoadsFirstPage() = runTest {
        val api = FakeTwitchApi()
        val model = newModel(api)
        api.nextStreams().complete(TwitchResult.Failed(TwitchError.Unavailable))
        model.open()
        testScheduler.advanceUntilIdle()

        api.nextStreams().complete(TwitchResult.Ok(TwitchPage(listOf(stream("a")), null)))
        model.retry()
        testScheduler.advanceUntilIdle()
        assertNull(api.streamCalls.last().third)
        assertEquals(listOf("a"), model.state.value.streams.items.map { it.login })
    }

    @Test
    fun loggedOutAnswerMarksState() = runTest {
        val api = FakeTwitchApi()
        val model = newModel(api)
        api.nextStreams().complete(TwitchResult.Failed(TwitchError.LoggedOut))
        model.open()
        testScheduler.advanceUntilIdle()
        assertTrue(model.state.value.loggedOut)
        assertEquals(TwitchError.LoggedOut, model.state.value.streams.error)
    }

    // ---- Search ----------------------------------------------------------------------------

    @Test
    fun queryWaits400MsBeforeSearching() = runTest {
        val api = FakeTwitchApi()
        val model = newModel(api)
        model.openSearch()
        model.setQuery("ab")

        testScheduler.advanceTimeBy(399)
        testScheduler.runCurrent()
        assertTrue(api.searchCalls.isEmpty())
        assertTrue(model.state.value.searching)

        testScheduler.advanceUntilIdle()
        assertEquals(listOf("ab"), api.searchCalls)
    }

    @Test
    fun staleSearchAnswerIsDiscarded() = runTest {
        val api = FakeTwitchApi()
        val model = newModel(api)
        val first = api.nextSearch()
        val second = api.nextSearch()

        model.setQuery("aa")
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("aa"), api.searchCalls)

        model.setQuery("bb")
        first.complete(TwitchResult.Ok(TwitchSearch(listOf(channel("old")), emptyList())))
        testScheduler.advanceUntilIdle()
        assertNull(model.state.value.search)

        second.complete(TwitchResult.Ok(TwitchSearch(listOf(channel("new")), emptyList())))
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("new"), model.state.value.search?.channels?.map { it.login })
        assertFalse(model.state.value.searching)
    }

    @Test
    fun shortQueryClearsSearchAndLongQueryIsCapped() = runTest {
        val api = FakeTwitchApi()
        val model = newModel(api)

        model.setQuery("ab")
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("ab"), api.searchCalls)

        model.setQuery(" a ")
        assertNull(model.state.value.search)
        assertFalse(model.state.value.searching)
        assertNull(model.state.value.searchError)

        model.setQuery("x".repeat(80))
        assertEquals(60, model.state.value.query.length)
        testScheduler.advanceUntilIdle()
        assertEquals(60, api.searchCalls.last().length)
    }

    @Test
    fun closeSearchClearsQueryAndResults() = runTest {
        val api = FakeTwitchApi()
        val model = newModel(api)
        model.openSearch()
        model.setQuery("ab")
        testScheduler.advanceUntilIdle()
        assertNotNull(model.state.value.search)

        model.closeSearch()
        assertFalse(model.state.value.searchOpen)
        assertEquals("", model.state.value.query)
        assertNull(model.state.value.search)
        assertFalse(model.state.value.searching)
    }

    // ---- Watchlist -------------------------------------------------------------------------

    @Test
    fun togglePinAddsAndRemovesOptimistically() = runTest {
        val api = FakeTwitchApi()
        val model = newModel(api)
        api.nextPins().complete(TwitchResult.Ok(listOf(channel("old"))))
        model.open()
        testScheduler.advanceUntilIdle()

        val put = api.nextPin()
        model.togglePin(channel("new"))
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("new", "old"), model.state.value.pins.items.map { it.login })
        assertEquals("new" to true, api.pinCalls.last())
        put.complete(TwitchResult.Ok(Unit))
        testScheduler.advanceUntilIdle()
        assertNull(model.state.value.notice)

        val delete = api.nextPin()
        model.togglePin(channel("old"))
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("new"), model.state.value.pins.items.map { it.login })
        assertEquals("old" to false, api.pinCalls.last())
        delete.complete(TwitchResult.Ok(Unit))
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("new"), model.state.value.pins.items.map { it.login })
    }

    @Test
    fun togglePinRevertsExactlyThatChangeOnError() = runTest {
        val api = FakeTwitchApi()
        val model = newModel(api)
        api.nextPins().complete(TwitchResult.Ok(listOf(channel("old"), channel("two"))))
        model.open()
        testScheduler.advanceUntilIdle()

        val put = api.nextPin()
        model.togglePin(channel("new"))
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("new", "old", "two"), model.state.value.pins.items.map { it.login })
        put.complete(TwitchResult.Failed(TwitchError.TooManyPins))
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("old", "two"), model.state.value.pins.items.map { it.login })
        assertEquals(TwitchError.TooManyPins, model.state.value.notice)

        model.noticeShown()
        assertNull(model.state.value.notice)

        val delete = api.nextPin()
        model.togglePin(channel("two"))
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("old"), model.state.value.pins.items.map { it.login })
        delete.complete(TwitchResult.Failed(TwitchError.Network))
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("old", "two"), model.state.value.pins.items.map { it.login })
        assertEquals(TwitchError.Network, model.state.value.notice)
    }

    @Test
    fun togglePinReportsOnlySavedChanges() = runTest {
        val api = FakeTwitchApi()
        val model = newModel(api)
        api.nextPins().complete(TwitchResult.Ok(listOf(channel("demo"))))
        model.open()
        testScheduler.advanceUntilIdle()
        var saved = 0

        val failing = api.nextPin()
        model.togglePin(channel("demo")) { saved++ }
        failing.complete(TwitchResult.Failed(TwitchError.Network))
        testScheduler.advanceUntilIdle()
        assertEquals(0, saved)

        val working = api.nextPin()
        model.togglePin(channel("demo")) { saved++ }
        testScheduler.advanceUntilIdle()
        assertEquals(0, saved)
        working.complete(TwitchResult.Ok(Unit))
        testScheduler.advanceUntilIdle()
        assertEquals(1, saved)
    }

    @Test
    fun staleStreamsReloadOnReopen() = runTest {
        val api = FakeTwitchApi()
        var time = 1_000_000L
        val model = TwitchBrowserModel(api, CoroutineScope(UnconfinedTestDispatcher(testScheduler)), now = { time })
        api.nextStreams().complete(TwitchResult.Ok(TwitchPage(listOf(stream("a")), null)))
        model.open()
        testScheduler.advanceUntilIdle()
        model.close()
        time += 60_000L
        model.open()
        testScheduler.advanceUntilIdle()
        assertEquals(1, api.streamCalls.size)
        model.close()
        time += 120_000L
        model.open()
        testScheduler.advanceUntilIdle()
        assertEquals(2, api.streamCalls.size)
    }

    @Test
    fun pinListAnsweredBeforeToggleIsAskedAgain() = runTest {
        val api = FakeTwitchApi()
        val model = newModel(api)
        val first = api.nextPins()
        model.open()
        testScheduler.advanceUntilIdle()
        api.nextPin().complete(TwitchResult.Ok(Unit))
        model.togglePin(channel("new"))
        testScheduler.advanceUntilIdle()
        api.nextPins().complete(TwitchResult.Ok(listOf(channel("new"), channel("old"))))
        first.complete(TwitchResult.Ok(listOf(channel("old"))))
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("new", "old"), model.state.value.pins.items.map { it.login })
        assertEquals(2, api.pinsCalls)
    }

    @Test
    fun pinListWaitsForRunningToggle() = runTest {
        val api = FakeTwitchApi()
        val model = newModel(api)
        val first = api.nextPins()
        model.open()
        testScheduler.advanceUntilIdle()
        val put = api.nextPin()
        model.togglePin(channel("new"))
        first.complete(TwitchResult.Ok(listOf(channel("old"))))
        testScheduler.advanceUntilIdle()
        // The server has not confirmed pinning yet: do not prompt, keep the entry.
        assertEquals(1, api.pinsCalls)
        assertEquals(setOf("new"), model.state.value.pinned)

        api.nextPins().complete(TwitchResult.Ok(listOf(channel("new"), channel("old"))))
        put.complete(TwitchResult.Ok(Unit))
        testScheduler.advanceUntilIdle()
        assertEquals(2, api.pinsCalls)
        assertEquals(setOf("new", "old"), model.state.value.pinned)
        assertFalse(model.state.value.pins.loading)
    }

    @Test
    fun togglePinIgnoresTapsWhileCallIsRunning() = runTest {
        val api = FakeTwitchApi()
        val model = newModel(api)
        val put = api.nextPin()

        model.togglePin(channel("a"))
        testScheduler.advanceUntilIdle()
        model.togglePin(channel("a"))
        testScheduler.advanceUntilIdle()
        assertEquals(1, api.pinCalls.size)

        put.complete(TwitchResult.Ok(Unit))
        testScheduler.advanceUntilIdle()
        model.togglePin(channel("a"))
        testScheduler.advanceUntilIdle()
        assertEquals(2, api.pinCalls.size)
    }

    // ---- Error messages --------------------------------------------------------------------

    @Test
    fun errorTextsAreReadable() {
        assertEquals("Your session has expired.", twitchErrorText(TwitchError.LoggedOut))
        assertEquals(
            "Please accept the terms of service once in your browser on the /terms page of your server.",
            twitchErrorText(TwitchError.TermsRequired),
        )
        assertEquals("Your account is not allowed to use the Twitch browser.", twitchErrorText(TwitchError.Forbidden))
        assertEquals("The server does not know the Twitch browser yet (update missing).", twitchErrorText(TwitchError.NotFound))
        assertEquals("Too many requests. Please wait a moment.", twitchErrorText(TwitchError.RateLimited))
        assertEquals("Your watchlist is full (100 channels).", twitchErrorText(TwitchError.TooManyPins))
        assertEquals("No Twitch access is configured on the server yet.", twitchErrorText(TwitchError.NotConfigured))
        assertEquals("Twitch is not responding right now.", twitchErrorText(TwitchError.Unavailable))
        assertEquals("No connection to the server.", twitchErrorText(TwitchError.Network))
    }

    /** Controls each response via a queue of [CompletableDeferred]; without an entry it returns an empty success. */
    private class FakeTwitchApi : TwitchApi {
        /** Calls as (game_id, language, after). */
        val streamCalls = mutableListOf<Triple<String?, String?, String?>>()
        val categoryCalls = mutableListOf<String?>()
        val searchCalls = mutableListOf<String>()
        /** Calls to [setTwitchPin] as (login, pinned). */
        val pinCalls = mutableListOf<Pair<String, Boolean>>()
        /** Number of watchlist fetches. */
        var pinsCalls = 0

        private val streamQueue = ArrayDeque<CompletableDeferred<TwitchResult<TwitchPage<TwitchStream>>>>()
        private val categoryQueue = ArrayDeque<CompletableDeferred<TwitchResult<TwitchPage<TwitchCategory>>>>()
        private val searchQueue = ArrayDeque<CompletableDeferred<TwitchResult<TwitchSearch>>>()
        private val pinsQueue = ArrayDeque<CompletableDeferred<TwitchResult<List<TwitchChannel>>>>()
        private val pinQueue = ArrayDeque<CompletableDeferred<TwitchResult<Unit>>>()

        fun nextStreams() = CompletableDeferred<TwitchResult<TwitchPage<TwitchStream>>>().also { streamQueue += it }
        fun nextCategories() = CompletableDeferred<TwitchResult<TwitchPage<TwitchCategory>>>().also { categoryQueue += it }
        fun nextSearch() = CompletableDeferred<TwitchResult<TwitchSearch>>().also { searchQueue += it }
        fun nextPins() = CompletableDeferred<TwitchResult<List<TwitchChannel>>>().also { pinsQueue += it }
        fun nextPin() = CompletableDeferred<TwitchResult<Unit>>().also { pinQueue += it }

        override suspend fun twitchStreams(
            gameId: String?,
            language: String?,
            after: String?,
        ): TwitchResult<TwitchPage<TwitchStream>> {
            streamCalls += Triple(gameId, language, after)
            return streamQueue.removeFirstOrNull()?.await()
                ?: TwitchResult.Ok(TwitchPage<TwitchStream>(emptyList(), null))
        }

        override suspend fun twitchCategories(
            query: String?,
            after: String?,
        ): TwitchResult<TwitchPage<TwitchCategory>> {
            categoryCalls += query
            return categoryQueue.removeFirstOrNull()?.await()
                ?: TwitchResult.Ok(TwitchPage<TwitchCategory>(emptyList(), null))
        }

        override suspend fun twitchSearch(query: String): TwitchResult<TwitchSearch> {
            searchCalls += query
            return searchQueue.removeFirstOrNull()?.await()
                ?: TwitchResult.Ok(TwitchSearch(emptyList(), emptyList()))
        }

        override suspend fun twitchPins(): TwitchResult<List<TwitchChannel>> {
            pinsCalls++
            return pinsQueue.removeFirstOrNull()?.await() ?: TwitchResult.Ok(emptyList())
        }

        override suspend fun setTwitchPin(login: String, pinned: Boolean): TwitchResult<Unit> {
            pinCalls += login to pinned
            return pinQueue.removeFirstOrNull()?.await() ?: TwitchResult.Ok(Unit)
        }
    }
}
