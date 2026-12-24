package io.github.blackwellcode.streamvault.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.SourceFlags
import io.github.blackwellcode.streamvault.data.TwitchChannel
import io.github.blackwellcode.streamvault.live.LiveAlertSettings

/** Channel management: merging, toggle state, search, filter, and sorting. */
class ChannelEntriesTest {

    private fun own(name: String, live: Boolean = false, twitch: String? = name.lowercase(), foreign: Boolean = false) =
        Channel(name, name, null, live = live, vodCount = 1, latestTs = 0L, twitchLogin = twitch, foreign = foreign)

    private fun pin(login: String, live: Boolean = false) =
        TwitchChannel(login, login.replaceFirstChar(Char::uppercase), live, "", "Game", 3)

    private fun entry(login: String, live: Boolean = false) = channelEntries(null, listOf(pin(login, live)), null).single()

    @Test
    fun sameLoginBecomesOneEntry() {
        val list = channelEntries(
            listOf(own("Anna")), listOf(pin("anna", live = true), pin("dora")),
            mapOf("anna" to SourceFlags(true), "emil" to SourceFlags(false)),
        )
        assertEquals(listOf("anna", "dora", "emil"), list.map { it.login })
        val anna = list[0]
        assertTrue(anna.live && anna.pinned && anna.own != null)
        assertFalse(list[2].pinned)
        assertTrue(list.all { it.twitchSource })
    }

    @Test
    fun foreignAndYoutubeAreLeftOut() {
        val list = channelEntries(
            listOf(own("foreign", foreign = true), own("anna_youtube")), emptyList(), mapOf("bert_youtube" to SourceFlags(true)),
        )
        assertEquals(emptyList<ChannelEntry>(), list)
    }

    @Test
    fun ownChannelWithoutTwitchLoginIsNotSwitchable() {
        assertFalse(channelEntries(listOf(own("archive", twitch = null)), emptyList(), emptyMap()).single().twitchSource)
        assertTrue(channelEntries(listOf(own("archive", twitch = null)), emptyList(), mapOf("archive" to SourceFlags(true))).single().twitchSource)
    }

    @Test
    fun alertDefaultsDependOnOrigin() {
        val list = channelEntries(listOf(own("anna")), listOf(pin("dora")), mapOf("emil" to SourceFlags(true)))
        val settings = LiveAlertSettings(wanted = setOf("emil"))
        fun alert(i: Int, s: LiveAlertSettings) = switchesOf(list[i], s, null).alert
        assertTrue(alert(0, settings))
        assertFalse(alert(0, settings.copy(muted = setOf("anna"))))
        assertFalse(alert(1, settings))
        assertTrue(alert(1, settings.copy(wanted = setOf("dora"))))
        assertFalse("without watchlist there is no live status, so no alert", alert(2, settings))
        assertEquals(ChannelSwitches(alert = false, record = true), switchesOf(list[2], settings, mapOf("emil" to SourceFlags(true))))
    }

    @Test
    fun filtersMatchTheirSwitch() {
        val e = entry("anna", live = true)
        val off = ChannelSwitches(false, false)
        assertTrue(ChannelFilter.All.matches(e, off))
        assertTrue(ChannelFilter.Live.matches(e, off))
        assertFalse(ChannelFilter.Live.matches(e.copy(live = false), off))
        assertTrue(ChannelFilter.Alert.matches(e, off.copy(alert = true)))
        assertFalse(ChannelFilter.Alert.matches(e, off.copy(record = true)))
        assertTrue(ChannelFilter.Record.matches(e, off.copy(record = true)))
        assertFalse(ChannelFilter.Record.matches(e, off.copy(alert = true)))
    }

    @Test
    fun searchLooksAtNameAndLogin() {
        val e = entry("anna").copy(displayName = "Zoë Élan")
        assertTrue(matchesQuery(e, "  "))
        assertTrue(matchesQuery(e, " ANN "))
        assertTrue(matchesQuery(e, "éla"))
        assertFalse(matchesQuery(e, "bert"))
    }

    @Test
    fun sortingFallsBackToLiveThenName() {
        val list = listOf(entry("dora"), entry("carl", true), entry("bert"), entry("anna"))
        val on = ChannelSwitches(true, true)
        val off = ChannelSwitches(false, false)
        fun order(by: ChannelSort) = sortChannels(list, by) { if (it.login == "dora") on else off }.map { it.login }
        assertEquals(listOf("carl", "anna", "bert", "dora"), order(ChannelSort.Status))
        assertEquals(listOf("anna", "bert", "carl", "dora"), order(ChannelSort.Name))
        listOf(ChannelSort.Alert, ChannelSort.Record).forEach {
            assertEquals(listOf("dora", "carl", "anna", "bert"), order(it))
        }
    }

    @Test
    fun minutesAsClock() {
        assertEquals("00:00", formatMinute(0))
        assertEquals("08:05", formatMinute(485))
        assertEquals("23:59", formatMinute(1439))
    }

    @Test
    fun starredShowsOnlyFavorites() {
        val on = ChannelSwitches(true, true)
        val list = channelEntries(listOf(own("Anna")), listOf(pin("dora")), mapOf("emil" to SourceFlags(true)))
        assertEquals(listOf("dora"), list.filter { ChannelFilter.Starred.matches(it, on) }.map { it.login })
    }

    @Test
    fun statusTellsWhatTheChannelOffers() {
        val list = channelEntries(
            listOf(own("Anna"), own("Bert").copy(vodCount = 0), own("Carl", twitch = null).copy(vodCount = 0)),
            listOf(pin("dora"), pin("eva", live = true)),
            mapOf("emil" to SourceFlags(true)),
        ).associateBy { it.login }
        fun status(login: String) = entryStatus(list.getValue(login))
        assertEquals(formatVodCount(1), status("anna"))
        assertEquals("Server channel", status("bert"))
        assertEquals("Archive channel", status("carl"))
        assertEquals("Favorite", status("dora"))
        assertEquals("Server channel", status("emil"))
        assertEquals("Live · Game · ${formatViewers(3)}", status("eva"))
    }

    @Test
    fun unconfirmedStatusIsNotShownAsNotLive() {
        val unknown = pin("dora").copy(statusKnown = false)
        val e = channelEntries(null, listOf(unknown), null).single()
        assertEquals("Status unknown", entryStatus(e))
        assertFalse("the alert must not take it for proven offline", e.toTwitch().statusKnown)
        assertTrue("the library knows its own channels", channelEntries(listOf(own("Dora")), listOf(unknown), null).single().statusKnown)
        assertTrue(entry("anna").toTwitch().statusKnown)
    }
}
