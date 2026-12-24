package io.github.blackwellcode.streamvault.data

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** JVM tests for badge parsing and image lookup in [ChatBadges]. */
class ChatBadgesTest {

    private val base = "https://example.test/".toHttpUrl()

    @Test
    fun parseAcceptsRelativeAssetAndTwitchCdnUrls() {
        val body = """
            {"available":true,"badges":[
              {"set_id":"moderator","id":"1","image_url_4x":"/chat/badge-assets/moderator/1/4x.png"},
              {"set_id":"vip","id":"1","image_url_1x":"https://static-cdn.jtvnw.net/badges/vip.png"}
            ]}
        """.trimIndent()

        val badges = ChatBadges.parse(base, body)

        assertEquals(
            "https://example.test/chat/badge-assets/moderator/1/4x.png",
            badges.imageFor(ChatBadge("moderator", "1")),
        )
        assertEquals(
            "https://static-cdn.jtvnw.net/badges/vip.png",
            badges.imageFor(ChatBadge("vip", "1")),
        )
    }

    @Test
    fun parsePrefers2xImageAndSkipsBrokenUrls() {
        val body = """
            {"available":true,"badges":[
              {"set_id":"mystery","id":"1","image_url_1x":"/chat/badge-assets/mystery/1/1x.png",
               "image_url_2x":"/chat/badge-assets/mystery/1/2x.png","image_url_4x":"/chat/badge-assets/mystery/1/4x.png"},
              {"set_id":"broken","id":"1","image_url_1x":"https://foreign.example/badge.png"},
              {"set_id":"../x","id":"1","image_url_1x":"/chat/badge-assets/x.png"},
              {"set_id":"detour","id":"1","image_url_2x":"/chat/badge-assets/../../api/x/1x.png"}
            ]}
        """.trimIndent()

        val badges = ChatBadges.parse(base, body)

        assertEquals("https://example.test/chat/badge-assets/mystery/1/2x.png", badges.imageFor(ChatBadge("mystery", "1")))
        assertNull(badges.imageFor(ChatBadge("broken", "1")))
        assertNull(badges.imageFor(ChatBadge("detour", "1")))
    }

    @Test
    fun parseUnavailableReturnsEmpty() {
        val badges = ChatBadges.parse(base, """{"available":false,"badges":[{"set_id":"vip","id":"1"}]}""")
        assertEquals(ChatBadges.Empty, badges)
    }

    @Test
    fun exactIdWins() {
        val badges = ChatBadges(
            mapOf(
                "mystery/2" to "two",
                "mystery/3" to "three",
                "mystery/7" to "seven",
            ),
        )
        assertEquals("seven", badges.imageFor(ChatBadge("mystery", "7")))
    }

    @Test
    fun highestLowerIdInSameSetWins() {
        val badges = ChatBadges(
            mapOf(
                "mystery/2" to "two",
                "mystery/3" to "three",
                "other/9" to "foreign",
            ),
        )
        assertEquals("three", badges.imageFor(ChatBadge("mystery", "9")))
    }

    @Test
    fun nonNumericIdFallsBackToOneThenZero() {
        val withOne = ChatBadges(mapOf("mystery/1" to "one", "mystery/0" to "null"))
        assertEquals("one", withOne.imageFor(ChatBadge("mystery", "abc")))

        val withZero = ChatBadges(mapOf("mystery/0" to "null"))
        assertEquals("null", withZero.imageFor(ChatBadge("mystery", "abc")))
    }

    @Test
    fun unknownSetHasNoImage() {
        assertNull(ChatBadges.Empty.imageFor(ChatBadge("unknown", "1")))
    }

    @Test
    fun fixedTwitchBadgesAreAvailable() {
        val badges = ChatBadges.Empty
        assertEquals(
            "https://static-cdn.jtvnw.net/badges/v1/3267646d-33f0-4b17-b3df-f923a41db1d0/2",
            badges.imageFor(ChatBadge("moderator", "1")),
        )
        assertTrue(badges.imageFor(ChatBadge("subscriber", "12")) != null)
    }

    @Test
    fun serverImageOverridesFixedBadge() {
        val badges = ChatBadges(mapOf("moderator/1" to "https://example.test/own.png"))
        assertEquals("https://example.test/own.png", badges.imageFor(ChatBadge("moderator", "1")))
    }
}
