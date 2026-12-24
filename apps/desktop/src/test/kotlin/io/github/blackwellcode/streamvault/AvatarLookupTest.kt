package io.github.blackwellcode.streamvault

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.blackwellcode.streamvault.data.TwitchChannel
import io.github.blackwellcode.streamvault.data.TwitchError
import io.github.blackwellcode.streamvault.data.TwitchResult
import io.github.blackwellcode.streamvault.data.TwitchSearch
import io.github.blackwellcode.streamvault.platform.Prefs

class AvatarLookupTest {
    private val day = 24 * 60 * 60_000L
    private var now = 100 * day
    private val prefs = Prefs(null)
    private val asked = mutableListOf<String>()
    private var found = 0
    private var fail = false
    private fun pin(login: String, avatar: String? = null) = TwitchChannel(login, login, false, "", "", null, avatarUrl = avatar)
    private val known = mutableMapOf("alpha" to "https://example.com/alpha.png")

    private fun lookup() = AvatarLookup(
        search = { q ->
            asked += q
            if (fail) TwitchResult.Failed(TwitchError.entries.first())
            // The search also returns similar names; only the exact login counts.
            else TwitchResult.Ok(TwitchSearch(listOf(pin("${q}_2", "https://example.com/wrong.png"), pin(q, known[q])), emptyList()))
        },
        scope = CoroutineScope(Job() + Dispatchers.Unconfined), prefs = prefs, now = { now }, pauseMs = 0L, onFound = { found++ },
    )

    @Test fun `a missing picture is looked up and remembered`() {
        val l = lookup()
        l.fill(listOf(pin("alpha"), pin("bravo", "https://example.com/b.png")))
        assertEquals(listOf("alpha"), asked)
        assertEquals(1, found)
        assertEquals(listOf("https://example.com/alpha.png", "https://example.com/b.png"), l.fill(listOf(pin("alpha"), pin("bravo", "https://example.com/b.png"))).map { it.avatarUrl })
        assertEquals("no second call even after a restart", "https://example.com/alpha.png", lookup().fill(listOf(pin("alpha"))).single().avatarUrl)
        assertEquals(1, asked.size)
    }

    @Test fun `after signing out a running pass no longer reports or searches`() {
        val answer = CompletableDeferred<Unit>()
        val l = AvatarLookup(
            // Like a network call that does not notice the cancellation.
            search = { q ->
                asked += q
                withContext(NonCancellable) { answer.await() }
                TwitchResult.Ok(TwitchSearch(listOf(pin(q, "https://example.com/$q.png")), emptyList()))
            },
            scope = CoroutineScope(Job() + Dispatchers.Unconfined), prefs = prefs, now = { now }, pauseMs = 0L, onFound = { found++ },
        )
        l.fill(listOf(pin("alpha"), pin("bravo")))
        l.stop()
        answer.complete(Unit)
        assertEquals(listOf("alpha"), asked)
        assertEquals(0, found)
        l.fill(listOf(pin("alpha")))
        assertEquals("again after the next sign-in", 1, found)
    }

    @Test fun `a search for a notification reports nothing after signing out either`() = runTest {
        val answer = CompletableDeferred<Unit>()
        val l = AvatarLookup(
            search = { q ->
                answer.await()
                TwitchResult.Ok(TwitchSearch(listOf(pin(q, "https://example.com/$q.png")), emptyList()))
            },
            scope = CoroutineScope(Job() + Dispatchers.Unconfined), prefs = prefs, now = { now }, pauseMs = 0L, onFound = { found++ },
        )
        val result = async(start = CoroutineStart.UNDISPATCHED) { l.find("alpha") }
        testScheduler.runCurrent()
        l.stop()
        answer.complete(Unit)
        assertEquals(null, result.await())
        assertEquals(0, found)
    }

    @Test fun `a search still waiting at sign-out no longer starts`() = runTest {
        val answer = CompletableDeferred<Unit>()
        val l = AvatarLookup(
            search = { q ->
                asked += q
                answer.await()
                TwitchResult.Ok(TwitchSearch(listOf(pin(q, "https://example.com/$q.png")), emptyList()))
            },
            scope = CoroutineScope(Job() + Dispatchers.Unconfined), prefs = prefs, now = { now }, pauseMs = 0L, onFound = { found++ },
        )
        val first = async { l.find("alpha") }
        val waiting = async { l.find("bravo") }
        testScheduler.runCurrent()
        l.stop()
        answer.complete(Unit)
        assertEquals(null, first.await())
        assertEquals(null, waiting.await())
        assertEquals(listOf("alpha"), asked)
    }

    @Test fun `without a picture ask again only the next day`() {
        val l = lookup()
        l.fill(listOf(pin("none")))
        l.fill(listOf(pin("none")))
        assertEquals(1, asked.size)
        assertEquals(0, found)
        now += day
        l.fill(listOf(pin("none")))
        assertEquals(2, asked.size)
    }

    @Test fun `ask again after a week and keep the old picture meanwhile`() {
        lookup().fill(listOf(pin("alpha")))
        now += 7 * day
        fail = true
        assertEquals("https://example.com/alpha.png", lookup().fill(listOf(pin("alpha"))).single().avatarUrl)
        assertEquals(2, asked.size)
    }

    @Test fun `the old picture stays if the search no longer finds the channel`() {
        lookup().fill(listOf(pin("alpha")))
        now += 7 * day
        known.remove("alpha")
        lookup().fill(listOf(pin("alpha")))
        assertEquals("https://example.com/alpha.png", lookup().fill(listOf(pin("alpha"))).single().avatarUrl)
        assertEquals(2, asked.size)
    }

    @Test fun `pictures are remembered per server`() {
        var server = "https://one.example.com/"
        val l = AvatarLookup(
            search = { q ->
                asked += q
                TwitchResult.Ok(TwitchSearch(listOf(pin(q, "${server}proxy/$q.png")), emptyList()))
            },
            scope = CoroutineScope(Job() + Dispatchers.Unconfined), prefs = prefs, now = { now }, server = { server }, pauseMs = 0L, onFound = { found++ },
        )
        l.fill(listOf(pin("alpha")))
        server = "https://two.example.com/"
        l.fill(listOf(pin("alpha")))
        assertEquals("the second server is asked itself", 2, asked.size)
        assertEquals("https://two.example.com/proxy/alpha.png", l.fill(listOf(pin("alpha"))).single().avatarUrl)
        server = "https://one.example.com/"
        assertEquals("https://one.example.com/proxy/alpha.png", l.fill(listOf(pin("alpha"))).single().avatarUrl)
        assertEquals(2, asked.size)
    }

    @Test fun `stop asking after an error`() {
        fail = true
        lookup().fill(listOf(pin("alpha"), pin("bravo")))
        assertEquals(listOf("alpha"), asked)
        assertEquals(emptyMap<String, String>(), prefs.all)
    }

    @Test fun `a picture for a notification comes at once, a known one without a request`() = runTest {
        assertEquals("https://example.com/alpha.png", lookup().find("alpha"))
        assertEquals("https://example.com/alpha.png", lookup().find("alpha"))
        assertEquals(listOf("alpha"), asked)
        assertEquals(null, lookup().find("none"))
    }

    @Test fun `for a notification search again after a network error or a remembered miss`() = runTest {
        val l = lookup()
        l.fill(listOf(pin("fresh")))
        known["fresh"] = "https://example.com/fresh.png"
        fail = true
        assertEquals(null, l.find("fresh"))
        fail = false
        assertEquals("https://example.com/fresh.png", l.find("fresh"))
    }

    @Test fun `an outdated address is replaced and never returned again`() = runTest {
        lookup().find("alpha")
        assertEquals(null, lookup().find("alpha", broken = "https://example.com/alpha.png"))
        known["alpha"] = "https://example.com/fresh.png"
        val l = lookup()
        assertEquals("https://example.com/fresh.png", l.find("alpha", broken = "https://example.com/alpha.png"))
        // The new address does not load either: do not search in circles.
        val before = asked.size
        assertEquals(null, l.find("alpha", broken = "https://example.com/fresh.png"))
        assertEquals(before, asked.size)
    }
}
