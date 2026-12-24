package io.github.blackwellcode.streamvault.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.TwitchChannel

/** Settings, Channels: archive channels, server sources and stars, each login once. */
class ChannelEntriesTest {
    private fun own(
        name: String,
        displayName: String = name.replaceFirstChar { it.uppercase() },
        login: String? = name,
        live: Boolean = false,
        foreign: Boolean = false,
    ) = Channel(name, displayName, null, live = live, vodCount = 1, latestTs = 0L, twitchLogin = login, foreign = foreign)

    private fun fav(login: String, live: Boolean = false) =
        TwitchChannel(login, login.lowercase(), live = live, title = "T", gameName = "G", viewers = null)

    @Test fun `an own archive channel is fixed and carries its archive name`() {
        val entries = channelEntries(listOf(own("archive", login = "alpha")), emptyList(), null)
        val e = entries.single()
        assertEquals("alpha", e.login)
        assertEquals("Archive", e.displayName)
        assertEquals("archive", e.archive)
        assertTrue(e.fixed)
        assertFalse(e.live)
    }

    @Test fun `a server login without an archive is added as a fixed entry`() {
        val entries = channelEntries(listOf(own("archive", login = "alpha")), emptyList(), setOf("alpha", "bravo"))
        assertEquals(listOf("alpha", "bravo"), entries.map { it.login })
        val b = entries[1]
        assertTrue(b.fixed)
        assertNull(b.archive)
        assertEquals("bravo", b.displayName)
    }

    @Test fun `a star without the server is not fixed`() {
        val entries = channelEntries(null, listOf(fav("charlie")), null)
        val e = entries.single()
        assertEquals("charlie", e.login)
        assertFalse(e.fixed)
        assertNull(e.archive)
    }

    @Test fun `the same login from archive, server and star appears only once`() {
        val entries = channelEntries(
            listOf(own("archive", login = "alpha")),
            listOf(fav("ALPHA")),
            setOf("alpha"),
        )
        val e = entries.single()
        assertEquals("alpha", e.login)
        assertEquals("archive", e.archive)
        assertTrue(e.fixed)
    }

    @Test fun `YouTube names and foreign channels are missing`() {
        val entries = channelEntries(
            listOf(
                own("archive", login = "alpha"),
                own("sample_youtube", login = "sample_youtube"),
                own("delta", foreign = true),
            ),
            listOf(fav("echo_youtube"), fav("foxtrot")),
            setOf("golf_youtube", "hotel"),
        )
        assertEquals(listOf("alpha", "foxtrot", "hotel"), entries.map { it.login })
    }

    @Test fun `an unconfirmed star status is unknown and not offline`() {
        val unknown = fav("charlie").copy(statusKnown = false)
        assertFalse(channelEntries(null, listOf(unknown), null).single().statusKnown)
        assertTrue(channelEntries(null, listOf(fav("charlie")), null).single().statusKnown)
    }

    @Test fun `live first, then name ignoring case`() {
        val entries = channelEntries(
            listOf(
                own("zebra", displayName = "Zebra", login = "zebra"),
                own("apple", displayName = "apple", login = "apple"),
            ),
            listOf(fav("mike", live = true)),
            null,
        )
        assertEquals(listOf("mike", "apple", "zebra"), entries.map { it.login })
        assertTrue(entries.first().live)
    }

    @Test fun `without a channel list and without the server the stars remain`() {
        assertTrue(channelEntries(null, emptyList(), null).isEmpty())
        assertEquals(listOf("charlie"), channelEntries(null, listOf(fav("charlie")), null).map { it.login })
    }

    @Test fun `adding a channel accepts names, links and at-names`() {
        assertEquals("zulu", parseTwitchLogin("  Zulu "))
        assertEquals("zulu", parseTwitchLogin("https://www.twitch.tv/zulu"))
        assertEquals("zulu", parseTwitchLogin("twitch.tv/zulu/videos?filter=all"))
        assertEquals("zulu", parseTwitchLogin("@zulu"))
        assertNull(parseTwitchLogin(""))
        assertNull(parseTwitchLogin("no name!"))
        assertNull(parseTwitchLogin("sample_youtube"))
        assertNull(parseTwitchLogin("https://www.twitch.tv/videos/123456"))
        assertNull(parseTwitchLogin("twitch.tv/directory"))
    }

    @Test fun `search and filter narrow the list`() {
        val entries = listOf(
            ChannelEntry("zulu", "Zulu", null, live = true, archive = null, fixed = true),
            ChannelEntry("alpha", "Alpha", null, live = false, archive = null, fixed = false),
            ChannelEntry("own", "OwnChannel", null, live = false, archive = "own", fixed = true),
        )
        val switches = mapOf(
            "zulu" to ChannelSwitches(windows = false, record = true),
            "alpha" to ChannelSwitches(windows = true, record = false),
            "own" to ChannelSwitches(windows = true, record = false),
        )
        fun run(q: String, f: ChannelFilter) = filterChannels(entries, q, f) { switches.getValue(it.login) }.map { it.login }
        assertEquals(listOf("zulu", "alpha", "own"), run("", ChannelFilter.All))
        assertEquals(listOf("own"), run("channel", ChannelFilter.All))
        assertEquals(listOf("zulu"), run(" ZUL ", ChannelFilter.All))
        assertEquals(listOf("zulu"), run("", ChannelFilter.Live))
        assertEquals(listOf("alpha", "own"), run("", ChannelFilter.Windows))
        assertEquals(listOf("zulu"), run("", ChannelFilter.Record))
        assertEquals(listOf("alpha"), run("", ChannelFilter.Starred))
        assertEquals(emptyList<String>(), run("alpha", ChannelFilter.Record))
    }

    @Test fun `the admin tools find the archive by archive name or source name`() {
        fun src(name: String) = io.github.blackwellcode.streamvault.admin.SourceRow(name, "twitch", record = true, live = false, recording = false, sourceUrl = "")
        val team = io.github.blackwellcode.streamvault.admin.ArchiveRow("team_", listOf(src("team1_youtube"), src("team_")))
        val solo = io.github.blackwellcode.streamvault.admin.ArchiveRow("archive_x", listOf(src("source_x")))
        val all = listOf(team, solo)
        assertEquals(team, archiveFor(ChannelEntry("team_", "Team", null, false, archive = "team_", fixed = true), all))
        assertEquals(solo, archiveFor(ChannelEntry("source_x", "source_x", null, false, archive = null, fixed = true), all))
        assertNull(archiveFor(ChannelEntry("alpha", "Alpha", null, false, archive = null, fixed = false), all))
    }
}
