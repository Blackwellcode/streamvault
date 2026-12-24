package io.github.blackwellcode.streamvault

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.admin.ActionOutcome
import io.github.blackwellcode.streamvault.admin.AdminResult
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.TwitchApi
import io.github.blackwellcode.streamvault.data.TwitchCategory
import io.github.blackwellcode.streamvault.data.TwitchChannel
import io.github.blackwellcode.streamvault.data.TwitchError
import io.github.blackwellcode.streamvault.data.TwitchPage
import io.github.blackwellcode.streamvault.data.TwitchResult
import io.github.blackwellcode.streamvault.data.TwitchSearch
import io.github.blackwellcode.streamvault.data.TwitchStream
import io.github.blackwellcode.streamvault.desktop.live.LiveAlertSettings
import io.github.blackwellcode.streamvault.desktop.live.favoriteAlerts
import io.github.blackwellcode.streamvault.platform.Prefs

@OptIn(ExperimentalCoroutinesApi::class)
class TwitchFavoritesTest {

    private fun channel(login: String, live: Boolean = false, known: Boolean = true) =
        TwitchChannel(login, login, live, "Title", "Game", null, statusKnown = known)

    private class FakeApi : TwitchApi {
        var pins: TwitchResult<List<TwitchChannel>> = TwitchResult.Ok(emptyList())
        var pinCalls = 0
        val changes = mutableListOf<Pair<String, Boolean>>()
        var pinAnswer: TwitchResult<Unit> = TwitchResult.Ok(Unit)
        var pinGate: CompletableDeferred<Unit>? = null

        override suspend fun twitchStreams(gameId: String?, language: String?, after: String?): TwitchResult<TwitchPage<TwitchStream>> =
            TwitchResult.Ok(TwitchPage(emptyList(), null))
        override suspend fun twitchCategories(query: String?, after: String?): TwitchResult<TwitchPage<TwitchCategory>> =
            TwitchResult.Ok(TwitchPage(emptyList(), null))
        override suspend fun twitchSearch(query: String): TwitchResult<TwitchSearch> = TwitchResult.Ok(TwitchSearch(emptyList(), emptyList()))
        override suspend fun twitchPins(): TwitchResult<List<TwitchChannel>> = pins.also { pinCalls++ }
        override suspend fun setTwitchPin(login: String, pinned: Boolean): TwitchResult<Unit> {
            changes += login to pinned
            pinGate?.await()
            return pinAnswer
        }
    }

    private class FakeRecorder : TwitchRecorder {
        var sources: AdminResult<Map<String, Boolean>> = AdminResult.Ok(emptyMap())
        var answer: AdminResult<ActionOutcome> = AdminResult.Ok(ActionOutcome(true, null))
        var gate: CompletableDeferred<Unit>? = null
        var sourceCalls = 0
        val calls = mutableListOf<String>()

        override suspend fun sources() = sources.also { sourceCalls++ }
        override suspend fun add(login: String) = call("add $login")
        override suspend fun setRecord(login: String, on: Boolean) = call("record $login $on")
        private suspend fun call(what: String): AdminResult<ActionOutcome> {
            calls += what
            gate?.await()
            return answer
        }
    }

    private val api = FakeApi()
    private val recorder = FakeRecorder()
    private val prefs = Prefs(null)
    private lateinit var model: TwitchBrowserModel

    private fun TestScope.favorites(): TwitchFavorites {
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        model = TwitchBrowserModel(api, scope)
        return TwitchFavorites(model, api, recorder, scope, prefs) { testScheduler.currentTime }
    }

    // ---- Favorite only and notify --------------------------------------------------------

    @Test fun `favorite only remembers without notification and recording`() = runTest {
        val f = favorites()
        f.addOnly(channel("a"))
        assertEquals(listOf("a" to true), api.changes)
        assertTrue(f.state.value.notify.isEmpty())
        assertTrue(recorder.calls.isEmpty())
        // A second time does not take it out again.
        f.addOnly(channel("a"))
        assertEquals(setOf("a"), model.state.value.pinned)
    }

    @Test fun `notifying remembers the channel and stays saved`() = runTest {
        favorites().setNotify(channel("a"), true)
        assertEquals(listOf("a" to true), api.changes)
        val restarted = favorites()
        assertEquals(setOf("a"), restarted.state.value.notify)
        restarted.setNotify(channel("a"), false)
        assertTrue(favorites().state.value.notify.isEmpty())
    }

    @Test fun `removing also takes the notification away while the recording goes on`() = runTest {
        recorder.sources = AdminResult.Ok(mapOf("a" to true))
        val f = favorites()
        f.refresh()
        f.setNotify(channel("a"), true)
        f.remove(channel("a"))
        assertEquals(listOf("a" to true, "a" to false), api.changes)
        assertTrue(f.state.value.notify.isEmpty())
        assertTrue(recorder.calls.isEmpty())
        assertTrue(f.state.value.message!!.text.contains("still being recorded"))
    }

    @Test fun `a failed favorite with notification does not return unnoticed`() = runTest {
        val f = favorites()
        api.pinAnswer = TwitchResult.Failed(TwitchError.Network)
        f.setNotify(channel("a"), true)
        assertTrue(model.state.value.pinned.isEmpty())
        api.pinAnswer = TwitchResult.Ok(Unit)
        f.addOnly(channel("a"))
        assertEquals(setOf("a"), model.state.value.pinned)
        assertTrue(f.state.value.notify.isEmpty())
    }

    @Test fun `removing while being remembered leaves nothing half done`() = runTest {
        val f = favorites()
        api.pinGate = CompletableDeferred()
        f.setNotify(channel("a"), true)
        f.remove(channel("a"))
        assertEquals(setOf("a"), model.state.value.pinned)
        assertEquals(setOf("a"), f.state.value.notify)
    }

    // ---- Record ------------------------------------------------------------------------------

    @Test fun `a new channel is registered and remembered`() = runTest {
        val f = favorites()
        f.setRecord(channel("a"), true)
        assertEquals(listOf("add a"), recorder.calls)
        assertEquals(listOf("a" to true), api.changes)
        assertEquals(setOf("a"), f.state.value.recorded)
        assertTrue(f.state.value.message!!.ok)
        assertTrue(f.state.value.busy.isEmpty())
    }

    @Test fun `a registered channel is only toggled and never registered again`() = runTest {
        recorder.sources = AdminResult.Ok(mapOf("a" to false, "b" to true))
        val f = favorites()
        f.setRecord(channel("a"), true)
        f.setRecord(channel("b"), false)
        assertEquals(listOf("record a true", "record b false"), recorder.calls)
        // Turning off makes nobody a favorite.
        assertEquals(listOf("a" to true), api.changes)
    }

    @Test fun `nothing is written if the recording is already as wanted`() = runTest {
        recorder.sources = AdminResult.Ok(mapOf("a" to true))
        val f = favorites()
        f.setRecord(channel("a"), true)
        f.setRecord(channel("b"), false)
        assertTrue(recorder.calls.isEmpty())
        assertEquals(setOf("a"), f.state.value.recorded)
    }

    @Test fun `without a channel list nothing is written`() = runTest {
        recorder.sources = AdminResult.Failed("No connection to the server")
        val f = favorites()
        f.setRecord(channel("a"), true)
        assertTrue(recorder.calls.isEmpty())
        assertNull(f.state.value.recorded)
        assertFalse(f.state.value.message!!.ok)
        assertTrue(f.state.value.busy.isEmpty())
    }

    @Test fun `the old state stays if the server refuses`() = runTest {
        recorder.answer = AdminResult.Ok(ActionOutcome(false, "Invalid channel name."))
        val f = favorites()
        f.setRecord(channel("a"), true)
        assertEquals(emptySet<String>(), f.state.value.recorded)
        assertEquals("Invalid channel name.", f.state.value.message!!.text)
    }

    @Test fun `a second click does not count while toggling`() = runTest {
        recorder.gate = CompletableDeferred()
        val f = favorites()
        f.setRecord(channel("a"), true)
        assertEquals(setOf("a"), f.state.value.busy)
        f.setRecord(channel("a"), true)
        recorder.gate!!.complete(Unit)
        assertEquals(listOf("add a"), recorder.calls)
        assertTrue(f.state.value.busy.isEmpty())
    }

    @Test fun `the recording state is fetched again only after ten minutes`() = runTest {
        val f = favorites()
        f.refresh()
        f.refresh()
        assertEquals(1, recorder.sourceCalls)
        testScheduler.advanceTimeBy(10 * 60_000L)
        f.refresh()
        assertEquals(2, recorder.sourceCalls)
    }

    @Test fun `after an admin change the recording state is fetched at once`() = runTest {
        val f = favorites()
        f.refresh()
        recorder.sources = AdminResult.Ok(mapOf("a" to true))
        f.refresh(force = true)
        assertEquals(2, recorder.sourceCalls)
        assertEquals(setOf("a"), f.state.value.recorded)
    }

    @Test fun `signing out while toggling does not disturb the next job`() = runTest {
        recorder.gate = CompletableDeferred()
        val f = favorites()
        f.setRecord(channel("a"), true)
        f.reset()
        assertTrue(f.state.value.busy.isEmpty())
        assertNull(f.state.value.message)
        f.setRecord(channel("a"), true)
        testScheduler.advanceUntilIdle()
        assertEquals(setOf("a"), f.state.value.busy)
        f.setRecord(channel("a"), true)
        assertEquals(listOf("add a", "add a"), recorder.calls)
        recorder.gate!!.complete(Unit)
        assertTrue(f.state.value.busy.isEmpty())
    }

    @Test fun `signing out forgets the server state but not the wish`() = runTest {
        recorder.sources = AdminResult.Ok(mapOf("a" to true))
        val f = favorites()
        f.refresh()
        f.setNotify(channel("a"), true)
        f.reset()
        assertNull(f.state.value.recorded)
        assertEquals(setOf("a"), f.state.value.notify)
        f.refresh()
        assertEquals(setOf("a"), f.state.value.recorded)
    }

    // ---- Notifications -------------------------------------------------------------------------------

    @Test fun `only channels with a wish that were offline before are reported`() = runTest {
        val f = favorites()
        val alerts = mutableListOf<List<String>>()
        val watch = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        watch.launch { f.watch { list -> alerts += list.map { it.login } } }
        testScheduler.advanceTimeBy(300_000L)
        assertEquals("no query without a wish", 0, api.pinCalls)

        api.pins = TwitchResult.Ok(listOf(channel("a"), channel("b"), channel("c", live = true)))
        f.setNotify(channel("a"), true)
        f.setNotify(channel("c"), true)
        api.pins = TwitchResult.Ok(listOf(channel("a", live = true), channel("b", live = true), channel("c", live = true)))
        testScheduler.advanceTimeBy(61_000L)
        assertEquals(listOf(listOf("a")), alerts)

        testScheduler.advanceTimeBy(300_000L)
        assertEquals("only once per stream", 1, alerts.size)
        watch.cancel()
    }

    @Test fun `an outage does not count as offline`() {
        var now = 0L
        val t = FavoriteLiveTracker({ now }, cooldownMs = 1_000)
        assertTrue(t.update(listOf(channel("a", live = true))).isEmpty())
        assertTrue(t.update(listOf(channel("a", known = false))).isEmpty())
        assertTrue(t.update(listOf(channel("a", live = true))).isEmpty())
        // Unknown the first time: no report afterwards either without a confirmed "offline".
        assertTrue(t.update(listOf(channel("b", known = false))).isEmpty())
        assertTrue(t.update(listOf(channel("b", live = true))).isEmpty())
    }

    @Test fun `a flickering status reports only once`() {
        var now = 0L
        val t = FavoriteLiveTracker({ now }, cooldownMs = 1_000)
        t.update(listOf(channel("a")))
        assertEquals(1, t.update(listOf(channel("a", live = true))).size)
        t.update(listOf(channel("a")))
        now = 500
        assertTrue(t.update(listOf(channel("a", live = true))).isEmpty())
        t.update(listOf(channel("a")))
        now = 2_000
        assertEquals(1, t.update(listOf(channel("a", live = true))).size)
    }

    @Test fun `polling continues after an error`() = runTest {
        val f = favorites()
        var alerts = 0
        val watch = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        api.pins = TwitchResult.Ok(listOf(channel("a")))
        f.setNotify(channel("a"), true)
        watch.launch { f.watch { alerts++ } }
        api.pins = TwitchResult.Failed(TwitchError.Network)
        testScheduler.advanceTimeBy(61_000L)
        api.pins = TwitchResult.Ok(listOf(channel("a", live = true)))
        testScheduler.advanceTimeBy(61_000L)
        assertEquals(1, alerts)
        watch.cancel()
    }

    @Test fun `own channels are not reported twice`() {
        val own = Channel("archive", "Archive", null, live = true, vodCount = 1, latestTs = 0, twitchLogin = "a")
        val live = listOf(channel("a", live = true), channel("b", live = true))
        assertEquals(listOf("b"), favoriteAlerts(live, listOf(own), LiveAlertSettings()).map { it.liveKey })
        // Muted in the settings, but explicitly wanted for the favorite.
        assertEquals(listOf("archive", "b"), favoriteAlerts(live, listOf(own), LiveAlertSettings(muted = setOf("archive"))).map { it.name })
        assertTrue(favoriteAlerts(live, listOf(own), LiveAlertSettings(enabled = false)).isEmpty())
    }
}
