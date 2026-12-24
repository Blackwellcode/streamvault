package io.github.blackwellcode.streamvault.desktop.search

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import io.github.blackwellcode.streamvault.data.ApiResult
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.ChannelList
import io.github.blackwellcode.streamvault.data.Vod
import io.github.blackwellcode.streamvault.data.VodPage

/** Two pages of the same channel with an overlapping VOD do not produce a duplicate search result. */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelOverlapTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private fun channel(name: String) =
        Channel(name = name, displayName = name, avatarUrl = null, live = false, vodCount = 1, latestTs = 0)

    private fun vod(channel: String, title: String) =
        Vod(channel, "$title.mp4", title, "Game", 60, 1_000, null, "", "", "")

    @Test fun overlappingVodOnSecondPageIsNotDuplicated() = runTest(dispatcher) {
        val vm = SearchViewModel(
            loadChannels = { ApiResult.Ok(ChannelList("admin", true, listOf(channel("a"), channel("b")))) },
            loadVods = { c, p ->
                if (c == "a") ApiResult.Ok(VodPage(p, 2, 4, listOf(vod(c, "shared"), vod(c, "page$p"))))
                else ApiResult.Ok(VodPage(p, 1, 1, listOf(vod(c, "Raid $c"))))
            },
            onLoggedOut = {},
            pauseMs = 600,
            maxPagesPerChannel = 3,
            clock = { 0L },
        )

        vm.rebuild()
        // Pages 1 and 2 of channel a are processed, channel b is still waiting on the pause.
        testScheduler.advanceTimeBy(600)
        testScheduler.runCurrent()
        vm.setQuery("shared")

        assertEquals(1, vm.state.value.results.vods.size)
        advanceUntilIdle()
    }
}
