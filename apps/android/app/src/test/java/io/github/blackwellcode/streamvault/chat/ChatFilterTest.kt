package io.github.blackwellcode.streamvault.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.data.ChatMessage
import io.github.blackwellcode.streamvault.player.FakeSharedPreferences

class ChatFilterTest {
    private fun msg(user: String, text: String, notice: Boolean = false) =
        ChatMessage(0.0, user, text, null, isNotice = notice)

    @Test fun highlightsWholeWordsCaseInsensitive() {
        val filter = ChatFilter(highlightWords = listOf("gg"))
        assertTrue(filter.highlights(msg("a", "GG wp")))
        assertTrue(filter.highlights(msg("a", "gg")))
        assertFalse(filter.highlights(msg("a", "eggs")))
        assertFalse(filter.highlights(msg("a", "egg")))
    }

    @Test fun highlightWordsWithSpecialCharactersAreEscaped() {
        val dots = ChatFilter(highlightWords = listOf("a.b"))
        assertTrue(dots.highlights(msg("a", "a.b")))
        assertFalse(dots.highlights(msg("a", "axb")))
        val plus = ChatFilter(highlightWords = listOf("c++"))
        assertTrue(plus.highlights(msg("a", "i love c++")))
        assertFalse(plus.highlights(msg("a", "cxx")))
    }

    @Test fun noticesAreNeverHiddenOrHighlighted() {
        val filter = ChatFilter(highlightWords = listOf("gg"), hiddenUsers = setOf("bob"), hideBots = true)
        val notice = msg("bob", "GG", notice = true)
        assertFalse(filter.hides(notice))
        assertFalse(filter.highlights(notice))
        assertEquals(listOf(notice), filter.apply(listOf(notice)))
    }

    @Test fun hidesHiddenUsersCaseInsensitive() {
        val filter = ChatFilter(hiddenUsers = setOf("bob"))
        assertTrue(filter.hides(msg("Bob", "hi")))
        assertTrue(filter.hides(msg("bob", "hi")))
        assertFalse(filter.hides(msg("alice", "hi")))
    }

    @Test fun hidesBotsOnlyWhenHideBotsIsOn() {
        val off = ChatFilter(hideBots = false)
        assertFalse(off.hides(msg("nightbot", "hi")))
        val on = ChatFilter(hideBots = true)
        assertTrue(on.hides(msg("NightBot", "hi")))
        assertFalse(on.hides(msg("alice", "hi")))
    }

    @Test fun applyDropsHiddenMessages() {
        val filter = ChatFilter(hiddenUsers = setOf("bob"))
        val kept = msg("alice", "hi")
        assertEquals(listOf(kept), filter.apply(listOf(kept, msg("bob", "hi"))))
    }

    @Test fun parseListTrimsLowercasesAndDeduplicates() {
        assertEquals(listOf("a", "b"), ChatFilter.parseList("A, b\n a"))
    }

    @Test fun prefsStoreAndReloadOnSameStore() {
        val store = FakeSharedPreferences()
        val first = ChatFilterPrefs(store)
        first.setHighlightWords("GG, wp")
        first.setHiddenUsers("Bob")
        first.setHideBots(true)

        val second = ChatFilterPrefs(store)
        assertEquals(listOf("gg", "wp"), second.state.value.highlightWords)
        assertEquals(setOf("bob"), second.state.value.hiddenUsers)
        assertTrue(second.state.value.hideBots)
    }

    @Test fun setUserHiddenPersistsLowercaseAndCanUnhide() {
        val store = FakeSharedPreferences()
        ChatFilterPrefs(store).setUserHidden("  BoB  ", true)
        assertEquals(setOf("bob"), ChatFilterPrefs(store).state.value.hiddenUsers)
        ChatFilterPrefs(store).setUserHidden("BOB", false)
        assertTrue(ChatFilterPrefs(store).state.value.hiddenUsers.isEmpty())
    }

    @Test fun setUserHiddenIgnoresBlankName() {
        val store = FakeSharedPreferences()
        val prefs = ChatFilterPrefs(store)
        prefs.setUserHidden("  ", true)
        assertTrue(prefs.state.value.hiddenUsers.isEmpty())
        assertTrue(ChatFilterPrefs(store).state.value.hiddenUsers.isEmpty())
    }

    @Test fun hidesUserForSearchHits() {
        val filter = ChatFilter(hiddenUsers = setOf("bob"), hideBots = true)
        assertTrue(filter.hidesUser("Bob"))
        assertTrue(filter.hidesUser("Nightbot"))
        assertFalse(filter.hidesUser("alice"))
    }

    @Test fun identifiesOnlyCommandLikeWholeLines() {
        listOf("!sr lied", "  !so").forEach { assertTrue(ChatFilter.isCommand(it)) }
        listOf("!!!", "! hello", "hey !sr", "").forEach { assertFalse(ChatFilter.isCommand(it)) }
    }

    @Test fun hideCommandsCanBeToggledAndNeverHidesNotices() {
        val command = msg("alice", "!sr lied")
        assertFalse(ChatFilter().hides(command))
        val filter = ChatFilter(hideCommands = true)
        assertTrue(filter.hides(command))
        assertFalse(filter.hides(msg("alice", "!sr lied", notice = true)))
        assertFalse(filter.hides(msg("alice", "hello")))
        assertTrue(filter.hidesLine("alice", "!so", false))
        assertFalse(filter.hidesLine("alice", "!so", true))
    }

    @Test fun hideCommandsPreferencePersists() {
        val store = FakeSharedPreferences()
        ChatFilterPrefs(store).setHideCommands(true)
        assertTrue(ChatFilterPrefs(store).state.value.hideCommands)
    }
}
