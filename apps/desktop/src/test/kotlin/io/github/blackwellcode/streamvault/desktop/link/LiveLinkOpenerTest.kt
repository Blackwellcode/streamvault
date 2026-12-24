package io.github.blackwellcode.streamvault.desktop.link

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.LiveResult
import io.github.blackwellcode.streamvault.data.LiveStatus

class LiveLinkOpenerTest {

    private val ready = LiveStatus(
        ready = true,
        twitchLive = true,
        title = "",
        game = "",
        viewers = null,
        playlistUrl = null,
    )

    private fun channel(name: String, login: String?) = Channel(
        name = name,
        displayName = name,
        avatarUrl = null,
        live = true,
        vodCount = 0,
        latestTs = 0L,
        twitchLogin = login,
    )

    @Test
    fun okOpensKnownChannelIgnoringCase() = runTest {
        val known = listOf(channel("archivename", "KILNMOTH"), channel("other", "someone"))
        val opener = LiveLinkOpener { LiveResult.Ok(ready) }

        val outcome = opener.resolve("kilnmoth", known)

        assertTrue(outcome is LiveLinkOutcome.Open)
        val opened = (outcome as LiveLinkOutcome.Open).channel
        assertEquals("archivename", opened.name)
        // Keep the library channel unchanged (display name, archive name), do not rewrite it.
        assertEquals("KILNMOTH", opened.twitchLogin)
    }

    @Test
    fun okWithoutMatchOpensPlainChannel() = runTest {
        val known = listOf(channel("archivename", "somebody"))
        val opener = LiveLinkOpener { LiveResult.Ok(ready) }

        val outcome = opener.resolve("kilnmoth", known)

        assertTrue(outcome is LiveLinkOutcome.Open)
        val opened = (outcome as LiveLinkOutcome.Open).channel
        assertEquals("kilnmoth", opened.name)
        assertEquals("kilnmoth", opened.twitchLogin)
    }

    @Test
    fun notFoundBecomesNotAvailable() = runTest {
        val opener = LiveLinkOpener { LiveResult.NotFound }

        assertEquals(LiveLinkOutcome.NotAvailable("kilnmoth"), opener.resolve("kilnmoth", null))
    }

    @Test
    fun missingRightsAndTooManyChannelsAreTold() = runTest {
        assertEquals(LiveLinkOutcome.NotAvailable("demo"), LiveLinkOpener { LiveResult.Forbidden }.resolve("demo", null))
        val outcome = LiveLinkOpener { LiveResult.TooManyLive }.resolve("demo", null)
        val text = liveLinkMessage(outcome)!!.second
        assertTrue(text, "Too many other channels are running at the same time" in text)
    }

    @Test
    fun loggedOutStaysLoggedOut() = runTest {
        val opener = LiveLinkOpener { LiveResult.LoggedOut }

        assertEquals(LiveLinkOutcome.LoggedOut, opener.resolve("kilnmoth", null))
    }

    @Test
    fun failureKeepsLoginAndReason() = runTest {
        val opener = LiveLinkOpener { LiveResult.Failed("x") }

        assertEquals(LiveLinkOutcome.Failed("kilnmoth", "x"), opener.resolve("kilnmoth", null))
    }

    @Test
    fun messagesForOpenAndLoggedOutAreNull() {
        assertNull(liveLinkMessage(LiveLinkOutcome.Open(channel("kilnmoth", "kilnmoth"))))
        assertNull(liveLinkMessage(LiveLinkOutcome.LoggedOut))
    }

    @Test
    fun messageForNotAvailableHasTitleAndLogin() {
        val message = liveLinkMessage(LiveLinkOutcome.NotAvailable("kilnmoth"))

        assertEquals("Channel not available", message?.first)
        assertTrue("Message names the login: $message", message?.second?.contains("kilnmoth") == true)
    }
}
