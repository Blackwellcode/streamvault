package io.github.blackwellcode.streamvault.search

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import io.github.blackwellcode.streamvault.data.ApiResult
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.ChannelList
import io.github.blackwellcode.streamvault.data.Vod
import io.github.blackwellcode.streamvault.data.VodPage

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    private fun channel(name: String) = Channel(name = name, displayName = name, avatarUrl = null, live = false, vodCount = 1, latestTs = 0)
    private fun vod(channel: String, title: String) =
        Vod(channel, "$title.mp4", title, "Game", 60, 1_000, null, "", "", "")

    private val channels = ApiResult.Ok(ChannelList("admin", true, listOf(channel("a"), channel("b"), channel("c"))))

    private class Calls { val times = mutableListOf<Long>(); val keys = mutableListOf<String>() }

    private fun TestScope.vm(
        calls: Calls,
        clock: () -> Long = { 0L },
        onLoggedOut: () -> Unit = {},
        loadChannels: suspend () -> ApiResult<ChannelList> = { channels },
        page: (String, Int) -> ApiResult<VodPage> = { c, p -> ApiResult.Ok(VodPage(p, 1, 1, listOf(vod(c, "Raid $c")))) },
    ) = SearchViewModel(
        loadChannels = loadChannels,
        loadVods = { c, p -> calls.times += testScheduler.currentTime; calls.keys += "$c/$p"; page(c, p) },
        onLoggedOut = onLoggedOut,
        pauseMs = 600,
        maxPagesPerChannel = 3,
        maxAgeMs = 10_000,
        clock = clock,
    )

    @Test fun pausesBeforeEveryRequestExceptTheFirstAcrossChannels() = runTest(dispatcher) {
        val calls = Calls()
        val vm = vm(calls)
        vm.rebuild(); advanceUntilIdle()
        assertEquals(listOf("a/1", "b/1", "c/1"), calls.keys)
        assertEquals(listOf(0L, 600L, 1200L), calls.times)
        assertEquals(3, vm.state.value.indexedVods)
        assertFalse(vm.state.value.indexing)
        assertFalse(vm.state.value.partial)
    }

    @Test fun pausesAfterAFailedChannelToo() = runTest(dispatcher) {
        val calls = Calls()
        val vm = vm(calls, page = { c, p -> if (c == "a") ApiResult.RateLimited else ApiResult.Ok(VodPage(p, 1, 1, listOf(vod(c, "x")))) })
        vm.rebuild(); advanceUntilIdle()
        assertEquals(listOf(0L, 600L, 1200L), calls.times)
        assertTrue(vm.state.value.partial)
    }

    @Test fun stopsAtPageLimitAndMarksPartial() = runTest(dispatcher) {
        val calls = Calls()
        val vm = vm(calls, page = { c, p -> ApiResult.Ok(VodPage(p, 10, 100, listOf(vod(c, "t$p")))) })
        vm.rebuild(); advanceUntilIdle()
        assertEquals(9, calls.keys.size)
        assertTrue(calls.keys.none { it.endsWith("/4") })
        assertTrue(vm.state.value.partial)
    }

    @Test fun completeIndexIsReusedUntilInvalidated() = runTest(dispatcher) {
        val calls = Calls()
        val vm = vm(calls)
        vm.ensureIndex(); advanceUntilIdle()
        vm.ensureIndex(); advanceUntilIdle()
        assertEquals(3, calls.keys.size)
        vm.invalidate()
        vm.ensureIndex(); advanceUntilIdle()
        assertEquals(6, calls.keys.size)
    }

    @Test fun invalidateDuringBuildForcesNextRebuild() = runTest(dispatcher) {
        val calls = Calls()
        val vm = vm(calls)
        vm.ensureIndex()
        testScheduler.advanceTimeBy(700) // second request running, build not finished yet
        vm.invalidate()
        advanceUntilIdle()
        assertEquals(3, calls.keys.size)
        vm.ensureIndex(); advanceUntilIdle()
        assertEquals(6, calls.keys.size)
    }

    @Test fun vodForgottenDuringBuildDoesNotComeBack() = runTest(dispatcher) {
        val vm = vm(Calls())
        vm.ensureIndex(); advanceUntilIdle()
        vm.rebuild()
        testScheduler.advanceTimeBy(700) // a and b were re-read, c is still there from the old index
        vm.forget("a", "Raid a.mp4")
        vm.forget("c", "Raid c.mp4")
        testScheduler.advanceTimeBy(100)
        assertEquals(listOf("Raid b"), vm.state.value.vods.map { it.title })
        advanceUntilIdle()
        assertEquals(listOf("Raid b"), vm.state.value.vods.map { it.title })
        vm.ensureIndex(); advanceUntilIdle() // next build shows the server state again
        assertEquals(3, vm.state.value.vods.size)
    }

    @Test fun rebuildKeepsOldHitsAndDropsVanishedOnes() = runTest(dispatcher) {
        val calls = Calls()
        var second = false
        val vm = vm(calls, page = { c, p ->
            when {
                !second -> ApiResult.Ok(VodPage(p, 1, 1, listOf(vod(c, "Raid $c"))))
                c == "a" -> ApiResult.Ok(VodPage(p, 1, 0, emptyList())) // VOD deleted on the server
                c == "b" -> ApiResult.NetworkError("gone")
                else -> ApiResult.Ok(VodPage(p, 1, 1, listOf(vod(c, "Raid $c"))))
            }
        })
        vm.setQuery("raid")
        vm.ensureIndex(); advanceUntilIdle()
        assertEquals(3, vm.state.value.results.vods.size)
        second = true
        vm.rebuild()
        testScheduler.advanceTimeBy(700)
        testScheduler.runCurrent()
        assertEquals(setOf("b", "c"), vm.state.value.results.vods.map { it.channel }.toSet())
        advanceUntilIdle()
        // Channel a was re-read and is empty, b was unreachable and keeps the old state.
        assertEquals(setOf("b", "c"), vm.state.value.results.vods.map { it.channel }.toSet())
        assertTrue(vm.state.value.partial)
    }

    @Test fun partialIndexIsRetriedOnNextOpen() = runTest(dispatcher) {
        val calls = Calls()
        val vm = vm(calls, page = { _, _ -> ApiResult.NetworkError("gone") })
        vm.ensureIndex(); advanceUntilIdle()
        vm.ensureIndex(); advanceUntilIdle()
        assertEquals(6, calls.keys.size)
    }

    @Test fun expiredIndexIsRebuilt() = runTest(dispatcher) {
        val calls = Calls()
        var now = 1_000L
        val vm = vm(calls, clock = { now })
        vm.ensureIndex(); advanceUntilIdle()
        now += 10_001
        vm.ensureIndex(); advanceUntilIdle()
        assertEquals(6, calls.keys.size)
    }

    @Test fun loggedOutDuringBuildClearsAndReports() = runTest(dispatcher) {
        val calls = Calls()
        var loggedOut = 0
        val vm = vm(calls, onLoggedOut = { loggedOut++ }, page = { c, p -> if (c == "b") ApiResult.LoggedOut else ApiResult.Ok(VodPage(p, 1, 1, listOf(vod(c, "x")))) })
        vm.setQuery("xx")
        vm.rebuild(); advanceUntilIdle()
        assertEquals(1, loggedOut)
        assertEquals(listOf("a/1", "b/1"), calls.keys)
        assertEquals(SearchUiState(), vm.state.value)
    }

    @Test fun channelLoadFailureShowsError() = runTest(dispatcher) {
        val calls = Calls()
        val vm = vm(calls, loadChannels = { ApiResult.ServerError(500) })
        vm.rebuild(); advanceUntilIdle()
        assertTrue(calls.keys.isEmpty())
        assertFalse(vm.state.value.indexing)
        assertTrue(vm.state.value.error != null)
    }

    @Test fun queryFindsIndexedVods() = runTest(dispatcher) {
        val calls = Calls()
        val vm = vm(calls)
        vm.rebuild(); advanceUntilIdle()
        vm.setQuery("raid b")
        assertEquals(listOf("Raid b"), vm.state.value.results.vods.map { it.title })
        vm.clear()
        assertEquals(SearchUiState(), vm.state.value)
    }
}
