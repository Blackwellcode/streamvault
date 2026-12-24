package io.github.blackwellcode.streamvault.desktop.live

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.blackwellcode.streamvault.TwitchBrowserModel
import io.github.blackwellcode.streamvault.TwitchFavorites
import io.github.blackwellcode.streamvault.TwitchRecorder
import io.github.blackwellcode.streamvault.admin.ActionOutcome
import io.github.blackwellcode.streamvault.admin.AdminResult
import io.github.blackwellcode.streamvault.data.AccountAlerts
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.TwitchApi
import io.github.blackwellcode.streamvault.data.TwitchCategory
import io.github.blackwellcode.streamvault.data.TwitchChannel
import io.github.blackwellcode.streamvault.data.TwitchError
import io.github.blackwellcode.streamvault.data.TwitchPage
import io.github.blackwellcode.streamvault.data.TwitchResult
import io.github.blackwellcode.streamvault.data.TwitchSearch
import io.github.blackwellcode.streamvault.data.TwitchStream
import io.github.blackwellcode.streamvault.platform.Prefs

/** Alert switches between PC and account. Own channel: archive "Demo", Twitch login "demo_". */
@OptIn(ExperimentalCoroutinesApi::class)
class AlertSyncTest {
    private object NoApi : TwitchApi {
        override suspend fun twitchStreams(gameId: String?, language: String?, after: String?): TwitchResult<TwitchPage<TwitchStream>> = TwitchResult.Ok(TwitchPage(emptyList(), null))
        override suspend fun twitchCategories(query: String?, after: String?): TwitchResult<TwitchPage<TwitchCategory>> = TwitchResult.Ok(TwitchPage(emptyList(), null))
        override suspend fun twitchSearch(query: String): TwitchResult<TwitchSearch> = TwitchResult.Ok(TwitchSearch(emptyList(), emptyList()))
        override suspend fun twitchPins(): TwitchResult<List<TwitchChannel>> = TwitchResult.Ok(emptyList())
        override suspend fun setTwitchPin(login: String, pinned: Boolean): TwitchResult<Unit> = TwitchResult.Ok(Unit)
    }

    private object NoRecorder : TwitchRecorder {
        override suspend fun sources() = AdminResult.Ok(emptyMap<String, Boolean>())
        override suspend fun add(login: String) = AdminResult.Ok(ActionOutcome(true, null))
        override suspend fun setRecord(login: String, on: Boolean) = AdminResult.Ok(ActionOutcome(true, null))
    }

    /** Server with the switches of each account. */
    private class Server(var user: String = "user_a") : AlertAccount {
        val values = mutableMapOf<String, MutableMap<String, Boolean>>()
        var loadError: TwitchError? = null
        val refused = mutableSetOf<String>()
        var gate: CompletableDeferred<Unit>? = null
        var loads = 0
        val saves = mutableListOf<Pair<String, Boolean>>()

        fun mine() = values.getOrPut(user) { mutableMapOf() }
        override suspend fun load(): TwitchResult<AccountAlerts> {
            loads++
            return loadError?.let { TwitchResult.Failed(it) } ?: TwitchResult.Ok(AccountAlerts(user, mine().toMap()))
        }

        override suspend fun save(login: String, on: Boolean): TwitchResult<Unit> {
            saves += login to on
            gate?.await()
            if (login in refused) return TwitchResult.Failed(TwitchError.Unavailable)
            mine()[login] = on
            return TwitchResult.Ok(Unit)
        }
    }

    private val server = Server()
    private var address = "https://one.example/"
    private val prefs = Prefs(null)
    private val syncPrefs = Prefs(null)
    private val favoritePrefs = Prefs(null)
    private val own = listOf(
        Channel("Demo", "Demo", null, live = false, vodCount = 1, latestTs = 0L, twitchLogin = "demo_"),
        Channel("video_youtube", "Video", null, live = false, vodCount = 1, latestTs = 0L),
    )

    private fun star(login: String) = TwitchChannel(login, login, false, "", "", null)

    private inner class Pc(test: TestScope) {
        private val scope = CoroutineScope(test.backgroundScope.coroutineContext + UnconfinedTestDispatcher(test.testScheduler))
        val alerts = LiveAlertPrefs(prefs)
        val favorites = TwitchFavorites(TwitchBrowserModel(NoApi, scope), NoApi, NoRecorder, scope, favoritePrefs)
        val sync = AlertSync(alerts, favorites, { own }, server, { address }, syncPrefs)
        private var running: Job? = null

        /** [twitch] = false: this account has no Twitch page, nothing is ever synced. */
        fun signIn(twitch: Boolean = true) {
            sync.signedIn()
            if (twitch) running = scope.launch { sync.run() }
        }

        /** Closes the app without signing out. */
        fun quit() = running?.cancel()

        fun signOut() {
            quit()
            sync.signedOut()
        }
        fun muted() = alerts.state.value.muted
        fun notify() = favorites.state.value.notify
    }

    @Test fun `the first time existing switches go up, the server wins`() = runTest {
        LiveAlertPrefs(prefs).setMuted("Demo", true)
        favoritePrefs.edit().putString("favorite_notify", "channel_a,channel_b").apply()
        server.mine() += mapOf("channel_b" to false, "channel_c" to true)
        val pc = Pc(this)
        pc.signIn()
        assertEquals(mapOf("channel_b" to false, "channel_c" to true, "demo_" to false, "channel_a" to true), server.mine())
        assertEquals(setOf("Demo"), pc.muted())
        assertEquals(setOf("channel_a", "channel_c"), pc.notify())
    }

    @Test fun `switching reaches the account at once, changes from elsewhere follow`() = runTest {
        val pc = Pc(this)
        pc.signIn()
        pc.alerts.setMuted("Demo", true)
        pc.favorites.setNotify(star("channel_a"), true)
        assertEquals(mapOf("demo_" to false, "channel_a" to true), server.mine())
        server.mine() += mapOf("demo_" to true, "channel_a" to false)
        advanceTimeBy(61_000)
        assertEquals(emptySet<String>(), pc.muted())
        assertEquals(emptySet<String>(), pc.notify())
        assertEquals("values taken from the server are not sent back", 2, server.saves.size)
    }

    @Test fun `a YouTube source stays a matter of this PC`() = runTest {
        val pc = Pc(this)
        pc.signIn()
        pc.alerts.setMuted("video_youtube", true)
        advanceTimeBy(61_000)
        assertEquals(emptyMap<String, Boolean>(), server.mine())
        assertEquals(setOf("video_youtube"), pc.muted())
    }

    @Test fun `without network the change is kept and goes up later, also after a restart`() = runTest {
        val first = Pc(this)
        first.signIn()
        server.loadError = TwitchError.Network
        first.favorites.setNotify(star("channel_a"), true)
        first.quit()
        runCurrent()
        assertEquals(emptyMap<String, Boolean>(), server.mine())
        server.loadError = null
        val second = Pc(this)
        second.signIn()
        assertEquals(mapOf("channel_a" to true), server.mine())
        assertEquals(setOf("channel_a"), second.notify())
    }

    @Test fun `another account does not get the switches of the previous one`() = runTest {
        val pc = Pc(this)
        pc.signIn()
        pc.alerts.setMuted("Demo", true)
        pc.favorites.setNotify(star("channel_a"), true)
        pc.signOut()
        runCurrent()
        server.user = "user_b"
        server.mine()["channel_c"] = true
        pc.signIn()
        assertEquals(mapOf("channel_c" to true), server.mine())
        assertEquals(emptySet<String>(), pc.muted())
        assertEquals(setOf("channel_c"), pc.notify())
        assertEquals(mapOf("demo_" to false, "channel_a" to true), server.values["user_a"])
    }

    @Test fun `after an account change, switches made before the first sync count`() = runTest {
        val pc = Pc(this)
        pc.signIn()
        pc.favorites.setNotify(star("channel_a"), true)
        pc.signOut()
        runCurrent()
        server.user = "user_b"
        server.loadError = TwitchError.Network
        pc.signIn()
        pc.favorites.setNotify(star("channel_d"), true)
        server.loadError = null
        advanceTimeBy(61_000)
        assertEquals(mapOf("channel_d" to true), server.mine())
        assertEquals(setOf("channel_d"), pc.notify())
    }

    @Test fun `older server - switches apply only here, asked rarely`() = runTest {
        server.loadError = TwitchError.NotFound
        val pc = Pc(this)
        pc.signIn()
        pc.alerts.setMuted("Demo", true)
        assertEquals(setOf("Demo"), pc.muted())
        val asked = server.loads
        advanceTimeBy(5 * 60_000)
        assertEquals(asked, server.loads)
        assertEquals(emptyList<Pair<String, Boolean>>(), server.saves)
        server.loadError = null
        advanceTimeBy(6 * 60_000)
        assertEquals(mapOf("demo_" to false), server.mine())
    }

    @Test fun `switched again during the transfer - the last state counts`() = runTest {
        val pc = Pc(this)
        pc.signIn()
        val gate = CompletableDeferred<Unit>()
        server.gate = gate
        pc.favorites.setNotify(star("channel_a"), true)
        pc.favorites.setNotify(star("channel_a"), false)
        server.gate = null
        gate.complete(Unit)
        runCurrent()
        assertEquals(mapOf("channel_a" to false), server.mine())
        assertEquals(emptySet<String>(), pc.notify())
    }

    @Test fun `a muted YouTube source survives the account change`() = runTest {
        val pc = Pc(this)
        pc.signIn()
        pc.alerts.setMuted("video_youtube", true)
        pc.alerts.setMuted("Demo", true)
        pc.signOut()
        server.user = "user_b"
        pc.signIn()
        assertEquals(setOf("video_youtube"), pc.muted())
    }

    @Test fun `a name in other letter case is the same account`() = runTest {
        val pc = Pc(this)
        pc.signIn()
        server.refused += "channel_a"
        pc.favorites.setNotify(star("channel_a"), true)
        pc.signOut()
        server.refused.clear()
        server.user = "User_A"
        pc.signIn()
        assertEquals(mapOf("channel_a" to true), server.mine())
        assertEquals(setOf("channel_a"), pc.notify())
    }

    @Test fun `an alert set on the phone survives adding only the star`() = runTest {
        server.mine()["channel_a"] = true
        val pc = Pc(this)
        pc.signIn()
        pc.favorites.addOnly(star("channel_a"))
        advanceTimeBy(61_000)
        assertEquals(mapOf("channel_a" to true), server.mine())
        assertEquals(setOf("channel_a"), pc.notify())
    }

    @Test fun `an account without the Twitch page passes nothing on to the next`() = runTest {
        val pc = Pc(this)
        pc.signIn()
        pc.signOut()
        // The switches of user_a stay as they are when someone else was signed in in between …
        pc.signIn(twitch = false)
        pc.favorites.setNotify(star("channel_d"), true)
        pc.signOut()
        pc.signIn()
        assertEquals(emptyMap<String, Boolean>(), server.mine())
        pc.signOut()
        // … and a third account does not get them either.
        pc.signIn(twitch = false)
        pc.favorites.setNotify(star("channel_e"), true)
        pc.signOut()
        server.user = "user_b"
        pc.signIn()
        assertEquals(emptyMap<String, Boolean>(), server.mine())
        assertEquals(emptySet<String>(), pc.notify())
    }

    @Test fun `switched before the first sync and restarted - still goes up`() = runTest {
        server.mine()["channel_a"] = false
        val first = Pc(this)
        first.signIn()
        first.quit()
        server.loadError = TwitchError.Network
        val second = Pc(this)
        second.signIn()
        second.favorites.setNotify(star("channel_a"), true)
        second.quit()
        server.loadError = null
        Pc(this).signIn()
        assertEquals(mapOf("channel_a" to true), server.mine())
    }

    @Test fun `three permanently refused channels do not block the others`() = runTest {
        favoritePrefs.edit().putString("favorite_notify", "channel_a,channel_b,channel_c,channel_d").apply()
        server.refused += setOf("channel_a", "channel_b", "channel_c")
        Pc(this).signIn()
        advanceTimeBy(61_000)
        assertEquals(mapOf("channel_d" to true), server.mine())
    }

    @Test fun `a refused channel does not hold up the others`() = runTest {
        favoritePrefs.edit().putString("favorite_notify", "channel_a,channel_b,channel_c").apply()
        server.refused += "channel_a"
        Pc(this).signIn()
        assertEquals(mapOf("channel_b" to true, "channel_c" to true), server.mine())
    }

    @Test fun `after signing out nothing goes up any more`() = runTest {
        favoritePrefs.edit().putString("favorite_notify", "channel_a,channel_b").apply()
        val gate = CompletableDeferred<Unit>()
        server.gate = gate
        val pc = Pc(this)
        pc.signIn()
        pc.signOut()
        runCurrent()
        pc.favorites.setNotify(star("channel_c"), true)
        gate.complete(Unit)
        runCurrent()
        assertEquals("the running call is cancelled, no second one follows", 1, server.saves.size)
        assertEquals(emptyMap<String, Boolean>(), server.mine())
        server.gate = null
        server.user = "user_b"
        pc.signIn()
        assertEquals("switched while signed out: belongs to no account", emptyMap<String, Boolean>(), server.mine())
    }

    @Test fun `removing the star switches the alert off in the account, an own channel stays on`() = runTest {
        favoritePrefs.edit().putString("favorite_notify", "channel_a,demo_").apply()
        val pc = Pc(this)
        pc.signIn()
        pc.favorites.remove(star("channel_a"))
        pc.favorites.dropNotify("demo_")
        assertEquals(mapOf("channel_a" to false, "demo_" to true), server.mine())
        assertEquals(emptySet<String>(), pc.muted())
    }

    @Test fun `the same user name on another server is another account`() = runTest {
        val pc = Pc(this)
        pc.signIn()
        server.refused += "channel_a"
        pc.alerts.setMuted("Demo", true)
        pc.favorites.setNotify(star("channel_a"), true)
        pc.signOut()
        runCurrent()
        address = "https://two.example/"
        server.values.clear()
        server.refused.clear()
        pc.signIn()
        assertEquals("nothing pending from the first server arrives here", emptyMap<String, Boolean>(), server.mine())
        assertEquals(emptySet<String>(), pc.muted())
        assertEquals(emptySet<String>(), pc.notify())
    }

    @Test fun `ending the wish on the star does not mute an own channel switched on`() = runTest {
        favoritePrefs.edit().putString("favorite_notify", "demo_").apply()
        LiveAlertPrefs(prefs).setMuted("Demo", true)
        syncPrefs.edit().putString("alert_sync_owner", "$address|user_a").apply()
        server.mine()["demo_"] = false
        val pc = Pc(this)
        pc.signIn()
        // As the channel list in the settings does it.
        pc.alerts.setMuted("Demo", false)
        pc.favorites.applyNotify("demo_", false)
        runCurrent()
        assertEquals(mapOf("demo_" to true), server.mine())
        assertEquals(emptySet<String>(), pc.muted())
        assertEquals(emptySet<String>(), pc.notify())
    }
}
