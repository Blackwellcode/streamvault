package io.github.blackwellcode.streamvault.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.TwitchChannel
import io.github.blackwellcode.streamvault.platform.Prefs

class ChannelSortTest {
    private fun e(login: String, live: Boolean = false) = ChannelEntry(login, login, null, live = live, archive = null, fixed = false)
    private val list = listOf(e("delta"), e("alpha"), e("charlie", live = true), e("bravo"))
    private val on = mapOf(
        "alpha" to ChannelSwitches(windows = false, record = false),
        "bravo" to ChannelSwitches(windows = true, record = false),
        "charlie" to ChannelSwitches(windows = false, record = false),
        "delta" to ChannelSwitches(windows = true, record = true),
    )
    private fun sorted(by: ChannelSort, reversed: Boolean = false) =
        sortChannels(list, ChannelOrder(by, reversed)) { on.getValue(it.login) }.map { it.login }

    @Test fun `sorts by every column, ties by live and then name`() {
        assertEquals(listOf("charlie", "alpha", "bravo", "delta"), sorted(ChannelSort.Status))
        assertEquals(listOf("alpha", "bravo", "charlie", "delta"), sorted(ChannelSort.Name))
        assertEquals(listOf("bravo", "delta", "charlie", "alpha"), sorted(ChannelSort.Windows))
        assertEquals(listOf("delta", "charlie", "alpha", "bravo"), sorted(ChannelSort.Record))
    }

    @Test fun `reversed turns only the chosen column`() {
        assertEquals(listOf("delta", "charlie", "bravo", "alpha"), sorted(ChannelSort.Name, reversed = true))
        assertEquals(listOf("charlie", "alpha", "bravo", "delta"), sorted(ChannelSort.Windows, reversed = true))
        assertEquals(listOf("alpha", "bravo", "delta", "charlie"), sorted(ChannelSort.Status, reversed = true))
    }

    @Test fun `clicking the same column reverses, another one starts from the front`() {
        val first = ChannelOrder().clicked(ChannelSort.Name)
        assertEquals(ChannelOrder(ChannelSort.Name), first)
        assertEquals(ChannelOrder(ChannelSort.Name, reversed = true), first.clicked(ChannelSort.Name))
        assertEquals(ChannelOrder(ChannelSort.Windows), first.clicked(ChannelSort.Name).clicked(ChannelSort.Windows))
    }

    @Test fun `the order stays saved`() {
        val prefs = Prefs(null)
        assertEquals(ChannelOrder(), ChannelListPrefs(prefs).order)
        ChannelListPrefs(prefs).order = ChannelOrder(ChannelSort.Record, reversed = true)
        assertEquals(ChannelOrder(ChannelSort.Record, reversed = true), ChannelListPrefs(prefs).order)
        prefs.edit().putString("order", "nonsense").apply()
        assertEquals(ChannelOrder(), ChannelListPrefs(prefs).order)
    }

    @Test fun `an entry knows game, title and viewers from the star or the own channel`() {
        val own = Channel("own", "Own", null, live = true, vodCount = 3, latestTs = 5L, twitchLogin = "own", viewers = 40, twitchTitle = "T", twitchGame = "G")
        val pin = TwitchChannel("zulu", "Zulu", live = true, title = "Raid", gameName = "WoW", viewers = 812)
        val (a, b) = channelEntries(listOf(own), listOf(pin), null)
        assertEquals(listOf("G", "T", 40, 3, 5L), listOf(a.game, a.title, a.viewers, a.vodCount, a.latestTs))
        assertEquals(listOf("WoW", "Raid", 812), listOf(b.game, b.title, b.viewers))
    }
}
