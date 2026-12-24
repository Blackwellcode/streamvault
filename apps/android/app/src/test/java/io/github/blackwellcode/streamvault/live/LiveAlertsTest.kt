package io.github.blackwellcode.streamvault.live

import android.graphics.Bitmap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.data.AccountAlerts
import io.github.blackwellcode.streamvault.data.ApiResult
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.ChannelList
import io.github.blackwellcode.streamvault.data.TwitchChannel
import io.github.blackwellcode.streamvault.player.FakeSharedPreferences

/** Live alerts: when one comes in, when it does not, and that no stream alerts twice. */
class LiveAlertsTest {

    private class Sink : LiveAlertSink {
        val shown = mutableListOf<String>()
        val removed = mutableListOf<String>()
        var cleared = 0
        override fun show(login: String, channel: Channel, own: Boolean, picture: Bitmap?) { shown += login }
        override fun remove(login: String) { removed += login }
        override fun removeAll() { cleared++ }
        var signInNeeded = 0
        var signInRemoved = 0
        override fun showSignInNeeded() { signInNeeded++ }
        override fun removeSignInNeeded() { signInRemoved++ }
    }

    private fun own(login: String, live: Boolean) =
        Channel(login, login, null, live = live, vodCount = 1, latestTs = 0L, twitchLogin = login)

    private fun pin(login: String, live: Boolean, known: Boolean = true) =
        TwitchChannel(login, login, live, "Title", "Game", 5, statusKnown = known)

    /** Account toggles, as stored by the server. */
    private class Account(vararg start: Pair<String, Boolean>) : LiveAlertServer {
        var values = mapOf(*start)
        var user = "pia"
        var failure: ApiResult<AccountAlerts>? = null
        var rejected: String? = null
        var saves = true
        val saved = mutableListOf<Pair<String, Boolean>>()
        var onSave: () -> Unit = {}
        var loads = 0
        override suspend fun load() = failure.also { loads++ } ?: ApiResult.Ok(AccountAlerts(user, values))
        override suspend fun save(login: String, on: Boolean): Boolean {
            onSave()
            if (!saves || login == rejected) return false
            saved += login to on
            values = values + (login to on)
            return true
        }
    }

    private class Setup {
        val prefs = FakeSharedPreferences()
        val sink = Sink()
        var channels: ApiResult<ChannelList> = ApiResult.ServerError(503)
        var pins: ApiResult<List<TwitchChannel>> = ApiResult.ServerError(503)
        var pinCalls = 0
        var now = 1_000_000_000L
        var minute = 12 * 60
        var gate: CompletableDeferred<Unit>? = null
        val logged = mutableListOf<String>()
        var account: Account? = null
        var picture: suspend (Channel) -> Bitmap? = { null }
        val store get() = LiveAlertStore(prefs)
        fun center(scope: CoroutineScope? = null) = LiveAlertCenter(
            LiveAlertStore(prefs), sink,
            channels = { gate?.await(); channels },
            pins = { pinCalls++; pins },
            now = { now }, minuteOfDay = { minute }, logError = { logged += it },
            server = account, picture = { picture(it) }, scope = scope,
        )
        fun server(vararg own: Channel, browser: Boolean = true) {
            channels = ApiResult.Ok(ChannelList("admin", true, own.toList(), browser))
        }
    }

    @Test
    fun expiredSessionAsksOnceInBackgroundUntilItWorksAgain() = runTest {
        val s = Setup()
        s.channels = ApiResult.LoggedOut
        s.center().check()
        assertEquals("the open app shows the sign-in itself", 0, s.sink.signInNeeded)

        s.center().check(background = true)
        s.center().check(background = true)
        assertEquals(1, s.sink.signInNeeded)

        s.server(own("anna", false))
        s.center().check(background = true)
        assertEquals(1, s.sink.signInRemoved)
        s.channels = ApiResult.LoggedOut
        s.center().check(background = true)
        assertEquals(2, s.sink.signInNeeded)

        s.center().signedOut()
        assertEquals("signing out removes the notification", 2, s.sink.signInRemoved)
    }

    @Test
    fun outageDoesNotAskToSignIn() = runTest {
        val s = Setup()
        s.center().check(background = true)
        assertEquals(0, s.sink.signInNeeded)
    }

    @Test
    fun goingLiveAlertsOnceAndNotOnFirstCheck() = runTest {
        val s = Setup()
        val center = s.center()
        s.server(own("anna", true), own("bert", false))
        center.check()
        assertEquals("an already running stream does not alert", emptyList<String>(), s.sink.shown)

        s.server(own("anna", true), own("bert", true))
        center.check()
        center.check()
        assertEquals(listOf("bert"), s.sink.shown)
    }

    @Test
    fun restartedProcessDoesNotRepeatAlert() = runTest {
        val s = Setup()
        s.server(own("bert", false))
        s.center().check()
        s.server(own("bert", true))
        s.center().check()
        s.center().check()
        assertEquals(listOf("bert"), s.sink.shown)
    }

    @Test
    fun shortDropDoesNotAlertAgainButLaterStreamDoes() = runTest {
        val s = Setup()
        val center = s.center()
        suspend fun step(live: Boolean, minutes: Int) {
            s.now += minutes * 60_000L
            s.server(own("bert", live))
            center.check()
        }
        step(false, 0); step(true, 1); step(false, 2); step(true, 2)
        assertEquals(listOf("bert"), s.sink.shown)
        assertEquals("the end removes the alert", listOf("bert"), s.sink.removed)
        step(false, 45); step(true, 1)
        assertEquals("cancellation long after the alert", listOf("bert"), s.sink.shown)
        step(false, 60); step(true, 11)
        assertEquals(listOf("bert", "bert"), s.sink.shown)
    }

    @Test
    fun failedRequestKeepsStateAndAlertsLater() = runTest {
        val s = Setup()
        val center = s.center()
        s.server(own("bert", false))
        center.check()
        s.channels = ApiResult.ServerError(503)
        center.check()
        assertEquals(1, s.logged.size)
        s.server(own("bert", true))
        center.check()
        assertEquals(listOf("bert"), s.sink.shown)
    }

    @Test
    fun mutedOpenAndQuietChannelsStaySilent() = runTest {
        val s = Setup()
        val center = s.center()
        s.server(own("anna", false), own("bert", false), own("carl", false))
        center.check()
        center.setChannel("anna", own = true, on = false)
        center.watching("bert")
        s.server(own("anna", true), own("bert", true), own("carl", false))
        center.check()
        assertEquals(emptyList<String>(), s.sink.shown)

        center.setQuiet(QuietHours(enabled = true, from = 22 * 60, to = 8 * 60))
        s.minute = 23 * 60
        s.server(own("anna", true), own("bert", true), own("carl", true))
        center.check()
        s.minute = 9 * 60
        center.check()
        assertEquals("discarded during the quiet period, not made up later", emptyList<String>(), s.sink.shown)
    }

    @Test
    fun disabledDoesNotAskServerAndReenablingDoesNotReportRunningStreams() = runTest {
        val s = Setup()
        val center = s.center()
        s.server(own("bert", false))
        center.check()
        center.setEnabled(false)
        s.server(own("bert", true))
        center.check()
        center.setEnabled(true)
        center.check()
        assertEquals(emptyList<String>(), s.sink.shown)
    }

    @Test
    fun pinsAreOnlyAskedAndReportedWhenWanted() = runTest {
        val s = Setup()
        val center = s.center()
        s.server()
        s.pins = ApiResult.Ok(listOf(pin("dora", false), pin("emil", false)))
        center.check()
        assertEquals(0, s.pinCalls)
        center.setChannel("dora", own = false, on = true)
        center.check()
        s.pins = ApiResult.Ok(listOf(pin("dora", true), pin("emil", true)))
        center.check()
        assertEquals(listOf("dora"), s.sink.shown)
    }

    @Test
    fun unknownStatusAndMissingPinListAreNotOffline() = runTest {
        val s = Setup()
        val center = s.center()
        center.setChannel("dora", own = false, on = true)
        s.server()
        s.pins = ApiResult.Ok(listOf(pin("dora", true)))
        center.check()
        s.pins = ApiResult.Ok(listOf(pin("dora", false, known = false)))
        center.check()
        s.pins = ApiResult.ServerError(500)
        center.check()
        s.pins = ApiResult.Ok(listOf(pin("dora", true)))
        center.check()
        assertEquals(emptyList<String>(), s.sink.shown)
    }

    @Test
    fun answerFromBeforeSignOutIsDropped() = runTest {
        val s = Setup()
        val center = s.center()
        s.server(own("bert", false))
        center.check()
        s.server(own("bert", true))
        s.gate = CompletableDeferred()
        val job = launch { center.check() }
        testScheduler.runCurrent()
        center.signedOut()
        s.gate?.complete(Unit)
        job.join()
        assertEquals(emptyList<String>(), s.sink.shown)
        assertEquals(1, s.sink.cleared)
        assertEquals(LiveAlertMemory(), LiveAlertStore(s.prefs).memory)
    }

    @Test
    fun quietHoursCrossMidnight() {
        val night = QuietHours(true, 22 * 60, 8 * 60)
        assertTrue(night.covers(22 * 60))
        assertTrue(night.covers(0))
        assertFalse(night.covers(8 * 60))
        assertFalse(night.covers(12 * 60))
        assertTrue(QuietHours(true, 60, 120).covers(60))
        assertFalse(QuietHours(true, 60, 120).covers(120))
        assertFalse(QuietHours(true, 60, 60).covers(60))
        assertFalse(night.copy(enabled = false).covers(0))
    }

    @Test
    fun settingsSurviveRestart() {
        val prefs = FakeSharedPreferences()
        val wanted = LiveAlertSettings(false, setOf("anna"), setOf("dora", "emil"), QuietHours(true, 61, 62))
        LiveAlertStore(prefs).update { wanted }
        assertEquals(wanted, LiveAlertStore(prefs).settings.value)
    }

    @Test
    fun ownChannelWinsOverPinAndIsLiveIfEitherSaysSo() {
        val list = liveCandidates(listOf(own("anna", false)), listOf(pin("anna", true), pin("dora", false)))
        assertEquals(listOf("anna", "dora"), list.map { it.login })
        assertTrue(list[0].own && list[0].live)
        assertFalse(list[1].own)
    }

    @Test
    fun textFallsBackWithoutTitle() {
        assertEquals(LiveAlertText("anna is live", "Tap to watch"), liveAlertText(own("anna", true)))
    }

    @Test
    fun pauseSilencesButRecordsAndEndsByItself() = runTest {
        val s = Setup()
        val center = s.center()
        s.server(own("anna", false), own("bert", false))
        center.check()
        center.pause(s.now + 60_000)
        s.server(own("anna", true), own("bert", false))
        center.check()
        assertEquals(emptyList<String>(), s.sink.shown)
        assertEquals(listOf("anna" to true), center.history.value.map { it.login to it.silent })

        s.now += 60_000
        s.server(own("anna", true), own("bert", true))
        center.check()
        assertEquals("only the new stream, nothing is delivered later", listOf("bert"), s.sink.shown)
        assertEquals(listOf("bert" to false, "anna" to true), center.history.value.map { it.login to it.silent })
    }

    @Test
    fun historyKeepsNewestFiveOncePerChannelAndSurvivesRestart() {
        fun e(login: String, at: Long) = LiveAlertEntry(login, login, at, silent = false)
        val old = (1..5L).map { e("k$it", 10 - it) }
        val history = LiveAlertEntry.add(old, listOf(e("k3", 20)))
        assertEquals(listOf("k3", "k1", "k2", "k4", "k5"), history.map { it.login })
        assertEquals(listOf("new", "k3", "k1", "k2", "k4"), LiveAlertEntry.add(history, listOf(e("new", 30))).map { it.login })

        val prefs = FakeSharedPreferences()
        LiveAlertStore(prefs).setHistory(history)
        assertEquals(history, LiveAlertStore(prefs).history.value)
        assertEquals(emptyList<LiveAlertEntry>(), LiveAlertEntry.parse(null))
    }

    @Test
    fun mutedOrWatchedChannelIsNotInHistoryAndSignOutClearsIt() = runTest {
        val s = Setup()
        val center = s.center()
        s.server(own("anna", false), own("bert", false), own("carl", false))
        center.check()
        center.setChannel("anna", own = true, on = false)
        center.watching("bert")
        s.server(own("anna", true), own("bert", true), own("carl", true))
        center.check()
        assertEquals(listOf("carl"), center.history.value.map { it.login })
        center.signedOut()
        assertEquals(emptyList<LiveAlertEntry>(), LiveAlertStore(s.prefs).history.value)
    }

    @Test
    fun pauseSurvivesRestart() {
        val s = Setup()
        s.center().pause(s.now + 5_000)
        val settings = s.center().settings.value
        assertTrue(settings.isPaused(s.now))
        assertFalse(settings.isPaused(s.now + 5_000))
    }

    private suspend fun Setup.goLive(center: LiveAlertCenter, login: String = "bert") {
        server(own(login, false))
        center.check()
        server(own(login, true))
    }

    @Test
    fun hintWaitsForPictureButNotForever() = runTest {
        val s = Setup()
        val center = s.center()
        val asked = mutableListOf<String>()
        s.picture = { asked += it.name; awaitCancellation() }
        s.goLive(center)
        val job = launch { center.check() }
        testScheduler.runCurrent()
        assertEquals(listOf("bert"), asked)
        assertEquals(emptyList<String>(), s.sink.shown)
        testScheduler.advanceTimeBy(StreamerPictures.TIMEOUT_MS + 1)
        assertEquals(listOf("bert"), s.sink.shown)
        job.join()
    }

    @Test
    fun cancelledCheckStillShowsHint() = runTest {
        val s = Setup()
        val center = s.center()
        s.picture = { awaitCancellation() }
        s.goLive(center)
        val job = launch { center.check() }
        testScheduler.runCurrent()
        job.cancelAndJoin()
        assertEquals("otherwise the stream would be remembered, but never alerted", listOf("bert"), s.sink.shown)
    }

    @Test
    fun changesWhilePictureLoadsDropTheHint() = runTest {
        val changes = listOf<(LiveAlertCenter) -> Unit>(
            { it.signedOut() },
            { it.setChannel("bert", own = true, on = false) },
            { it.watching("bert") },
        )
        for (change in changes) {
            val s = Setup()
            val center = s.center()
            val loading = CompletableDeferred<Unit>()
            s.picture = { loading.await(); null }
            s.goLive(center)
            val job = launch { center.check() }
            testScheduler.runCurrent()
            change(center)
            loading.complete(Unit)
            job.join()
            assertEquals(emptyList<String>(), s.sink.shown)
        }
    }

    @Test
    fun firstSyncMergesAndServerWins() = runTest {
        val s = Setup()
        s.store.update { it.with("dora", true).with("anna", false).with("emil", true) }
        val account = Account("emil" to false, "carl" to true).also { s.account = it }
        val center = s.center()
        center.sync()
        assertEquals(mapOf("emil" to false, "carl" to true, "dora" to true, "anna" to false), account.values)
        assertEquals(account.values, center.settings.value.explicit)
        assertEquals("turned off on the PC: a persistent alert disappears", listOf("emil"), s.sink.removed)

        account.saved.clear()
        account.values = account.values + ("dora" to false)
        center.sync()
        assertFalse(center.settings.value.isOn("dora", own = false))
        assertEquals("after that, only the server applies", emptyList<Pair<String, Boolean>>(), account.saved)
    }

    @Test
    fun bulkSwitchSyncsOnlyOnce() = runTest {
        val s = Setup()
        val account = Account().also { s.account = it }
        val center = s.center(this)
        center.sync()
        account.loads = 0
        center.setChannels(mapOf("anna" to true, "bert" to true, "dora" to false), on = false)!!.join()
        assertEquals(1, account.loads)
        assertEquals(mapOf("anna" to false, "bert" to false, "dora" to false), account.values)
        assertEquals(null, center.setChannels(emptyMap(), on = true))
    }

    @Test
    fun failedUploadIsRepeatedAfterRestart() = runTest {
        val s = Setup()
        val account = Account("dora" to true).also { s.account = it }
        val center = s.center()
        center.sync()
        account.saves = false
        center.setChannel("dora", own = false, on = false)
        center.sync()
        assertFalse("the old server value overwrites nothing", center.settings.value.isOn("dora", own = false))
        account.saves = true
        s.center().sync()
        assertEquals(mapOf("dora" to false), account.values)
        assertEquals(emptyMap<String, Boolean>(), s.store.pending)
    }

    @Test
    fun switchedAgainDuringUploadStaysPending() = runTest {
        val s = Setup()
        val account = Account().also { s.account = it }
        val center = s.center()
        center.setChannel("dora", own = false, on = true)
        account.onSave = { account.onSave = {}; center.setChannel("dora", own = false, on = false) }
        center.sync()
        assertEquals(mapOf("dora" to false), s.store.pending)
        center.sync()
        assertEquals(mapOf("dora" to false), account.values)
    }

    @Test
    fun newlyWantedRunningStreamIsNotReported() = runTest {
        val s = Setup()
        val account = Account().also { s.account = it }
        val center = s.center()
        s.server()
        center.check()
        account.values = mapOf("dora" to true)
        s.pins = ApiResult.Ok(listOf(pin("dora", true)))
        center.check()
        center.check()
        assertEquals(1, center.settings.value.wanted.size)
        assertEquals(emptyList<String>(), s.sink.shown)
    }

    @Test
    fun oldServerKeepsSwitchesLocalAndLaterUploadsThem() = runTest {
        for (answer in listOf(ApiResult.NotFound, ApiResult.Forbidden)) {
            val s = Setup()
            val account = Account().also { s.account = it; it.failure = answer }
            val center = s.center()
            center.setChannel("dora", own = false, on = true)
            center.sync()
            assertTrue(center.settings.value.isOn("dora", own = false))
            assertEquals(emptyList<Pair<String, Boolean>>(), account.saved)
            account.failure = null
            center.sync()
            assertEquals(mapOf("dora" to true), account.values)
        }
    }

    @Test
    fun outageKeepsPendingAndDoesNotStopHints() = runTest {
        val s = Setup()
        val account = Account().also { s.account = it; it.failure = ApiResult.ServerError(503) }
        val center = s.center()
        center.setChannel("dora", own = false, on = true)
        s.goLive(center)
        center.check()
        assertEquals(listOf("bert"), s.sink.shown)
        assertEquals(mapOf("dora" to true), s.store.pending)
        assertEquals(emptyList<Pair<String, Boolean>>(), account.saved)
    }

    @Test
    fun otherAccountGetsNothingFromThePreviousOne() = runTest {
        val s = Setup()
        val account = Account("anna" to false).also { s.account = it }
        val center = s.center()
        center.setChannel("dora", own = false, on = true)
        center.sync()
        account.saves = false
        center.setChannel("emil", own = false, on = true)
        center.sync()
        center.signedOut()

        account.saves = true
        account.saved.clear()
        account.user = "rolf"
        account.values = mapOf("carl" to true)
        center.sync()
        assertEquals(emptyList<Pair<String, Boolean>>(), account.saved)
        assertEquals(mapOf("carl" to true), center.settings.value.explicit)
        assertEquals(emptyMap<String, Boolean>(), s.store.pending)
    }

    @Test
    fun sameAccountKeepsPendingAcrossSignOut() = runTest {
        val s = Setup()
        val account = Account("dora" to true).also { s.account = it }
        val center = s.center()
        center.sync()
        account.saves = false
        center.setChannel("dora", own = false, on = false)
        center.signedOut()
        account.saves = true
        center.sync()
        assertEquals(mapOf("dora" to false), account.values)
    }

    @Test
    fun signOutDuringUploadStopsIt() = runTest {
        val s = Setup()
        val account = Account().also { s.account = it }
        val center = s.center()
        center.setChannel("anna", own = false, on = true)
        center.setChannel("dora", own = false, on = true)
        account.onSave = { center.signedOut() }
        center.sync()
        assertEquals(1, account.saved.size)
    }

    @Test
    fun mainSwitchDuringUploadDoesNotLeaveStalePending() = runTest {
        val s = Setup()
        val account = Account().also { s.account = it }
        val center = s.center()
        center.setChannel("dora", own = false, on = true)
        account.onSave = { center.setEnabled(false) }
        center.sync()
        assertEquals(emptyMap<String, Boolean>(), s.store.pending)
    }

    @Test
    fun rejectedChannelDoesNotBlockTheOthers() = runTest {
        val s = Setup()
        val account = Account().also { s.account = it; it.rejected = "anna" }
        val center = s.center()
        center.setChannel("anna", own = false, on = true)
        center.setChannel("dora", own = false, on = true)
        center.sync()
        assertEquals(mapOf("dora" to true), account.values)
        assertEquals(mapOf("anna" to true), s.store.pending)
    }

    @Test
    fun ownChannelConfirmedOnServerStillAlerts() = runTest {
        val s = Setup()
        val account = Account().also { s.account = it }
        val center = s.center()
        s.server(own("bert", false))
        center.check()
        account.values = mapOf("bert" to true)
        s.server(own("bert", true))
        center.check()
        assertEquals(listOf("bert"), s.sink.shown)
    }

    @Test
    fun avatarComesFromChannelListThenSearchAndIsRemembered() = runTest {
        var lists = 0
        val searched = mutableListOf<String>()
        val urls = AvatarUrls(
            channels = {
                lists++
                ApiResult.Ok(ChannelList("admin", true, listOf(own("anna", true).copy(name = "Anna's archive", avatarUrl = "a.png")), true))
            },
            search = { searched += it; ApiResult.Ok(if (it == "dora") "d.png" else null) },
        )
        assertEquals("a.png", urls.find("anna's archive"))
        assertEquals("a.png", urls.find("Anna"))
        assertEquals(1, lists)
        assertEquals("d.png", urls.find("dora"))
        assertEquals("d.png", urls.find("dora"))
        assertEquals(listOf("dora"), searched)
        assertEquals(null, urls.find("no login"))
        assertEquals("invalid names do not go into the search", listOf("dora"), searched)
        urls.forget("Dora")
        urls.find("dora")
        assertEquals(listOf("dora", "dora"), searched)
    }
}
