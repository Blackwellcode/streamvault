package io.github.blackwellcode.streamvault.data

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParsingTest {

    private val base = "https://example.test/".toHttpUrl()

    @Test
    fun loginCsrfFindsHiddenField() {
        val html = """<input type="hidden" name="csrf_token" value="abc123">"""
        assertEquals("abc123", Parsing.loginCsrf(html))
    }

    @Test
    fun loginCsrfWithoutFieldIsNull() {
        assertNull(Parsing.loginCsrf("<form><input name=\"username\"></form>"))
    }

    @Test
    fun metaCsrfFindsMetaTag() {
        val html = """<meta name="csrf-token" content="tok">"""
        assertEquals("tok", Parsing.metaCsrf(html))
    }

    @Test
    fun recentVodsBuildsAbsoluteUrls() {
        val body = """
            {"vods":[{"name":"a.mp4","streamer_name":"k","title":"Title",
            "thumb_url":"/thumb/k/a.mp4","duration_sec":120,"recorded_ts":1700000000,
            "category":"Gaming"}]}
        """.trimIndent()

        val page = Parsing.recentVods(base, body)

        assertEquals(1, page.vods.size)
        val vod = page.vods.single()
        assertEquals("k", vod.channel)
        assertEquals("a.mp4", vod.name)
        assertEquals("Title", vod.title)
        assertEquals("Gaming", vod.category)
        assertEquals(120L, vod.durationSec)
        assertEquals(1700000000L, vod.recordedTs)
        assertEquals("https://example.test/thumb/k/a.mp4", vod.thumbUrl)
        assertEquals("https://example.test/media/k/a.mp4", vod.mediaUrl)
        assertEquals("https://example.test/chat/vod/k/a.mp4", vod.chatUrl)
    }

    @Test
    fun recentVodsEncodesChannelWithSpaces() {
        val body = """
            {"vods":[{"name":"a.mp4","streamer_name":"Channel With Spaces",
            "thumb_url":"/thumb/k/a.mp4","duration_sec":1,"recorded_ts":2,
            "category":"x"}]}
        """.trimIndent()

        val vod = Parsing.recentVods(base, body).vods.single()

        assertEquals("https://example.test/thumb/k/a.mp4", vod.thumbUrl)
        assertEquals(
            "https://example.test/media/Channel%20With%20Spaces/a.mp4",
            vod.mediaUrl,
        )
        assertEquals(
            "https://example.test/chat/vod/Channel%20With%20Spaces/a.mp4",
            vod.chatUrl,
        )
    }

    @Test
    fun channelsParsesListAndRole() {
        val body = """
            {"role":"admin","vods_allowed":true,"channels":[
            {"name":"k","display_name":"K Channel","avatar_url":"/av/k.png",
            "live":true,"vod_count":5,"latest_ts":1700000123}]}
        """.trimIndent()

        val list = Parsing.channels(base, body)

        assertEquals("admin", list.role)
        assertTrue(list.vodsAllowed)
        assertEquals(1, list.channels.size)
        val channel = list.channels.single()
        assertEquals("k", channel.name)
        assertEquals("K Channel", channel.displayName)
        assertEquals("https://example.test/av/k.png", channel.avatarUrl)
        assertTrue(channel.live)
        assertEquals(5, channel.vodCount)
        assertEquals(1700000123L, channel.latestTs)
    }

    @Test
    fun channelsUsesBannerUrlWhenPresent() {
        val body = """
            {"channels":[{"name":"k","banner_url":"/banner/k/picture.jpg"}]}
        """.trimIndent()

        val channel = Parsing.channels(base, body).channels.single()

        assertEquals("https://example.test/banner/k/picture.jpg", channel.bannerUrl)
    }

    @Test
    fun channelsKeepsAbsoluteImageUrls() {
        val body = """
            {"channels":[{"name":"k","avatar_url":"https://cdn.example.org/a.png","banner_url":"https://cdn.example.org/b.jpg"}]}
        """.trimIndent()

        val channel = Parsing.channels(base, body).channels.single()

        assertEquals("https://cdn.example.org/a.png", channel.avatarUrl)
        assertEquals("https://cdn.example.org/b.jpg", channel.bannerUrl)
    }

    @Test
    fun channelsWithoutImageFieldsHaveNoUrls() {
        val body = """{"channels":[{"name":"k"}]}"""

        val channel = Parsing.channels(base, body).channels.single()

        assertNull(channel.avatarUrl)
        assertNull(channel.bannerUrl)
    }

    @Test
    fun channelsTreatsJsonNullAsMissing() {
        val body = """
            {"channels":[{"name":"k","avatar_url":null,"banner_url":null,"twitch_login":null,
              "viewers":null,"twitch_title":null,"twitch_game":null}]}
        """.trimIndent()

        val channel = Parsing.channels(base, body).channels.single()

        assertNull(channel.avatarUrl)
        assertNull(channel.bannerUrl)
        assertNull(channel.twitchLogin)
        assertNull(channel.viewers)
        assertNull(channel.twitchTitle)
        assertNull(channel.twitchGame)
        assertEquals("k", channel.liveKey)
    }

    @Test
    fun channelsParsesTwitchFields() {
        val body = """
            {"channels":[{"name":"archive","twitch_login":"login_k","twitch_live":true,"live":true,
              "viewers":42,"twitch_title":"Title","twitch_game":"Game"}]}
        """.trimIndent()

        val channel = Parsing.channels(base, body).channels.single()

        assertEquals("login_k", channel.twitchLogin)
        assertEquals("login_k", channel.liveKey)
        assertTrue(channel.twitchLive)
        assertTrue(channel.live)
        assertEquals(42, channel.viewers)
        assertEquals("Title", channel.twitchTitle)
        assertEquals("Game", channel.twitchGame)
    }

    @Test
    fun channelsTreatsNullTextAndBadViewersAsMissing() {
        val body = """
            {"channels":[
              {"name":"a","avatar_url":"null","banner_url":"","twitch_login":"","viewers":0},
              {"name":"b","avatar_url":"/avatar/b?v=1","viewers":-3},
              {"name":"c","viewers":"many","twitch_live":true}
            ]}
        """.trimIndent()

        val (a, b, c) = Parsing.channels(base, body).channels

        assertNull(a.avatarUrl)
        assertNull(a.bannerUrl)
        assertEquals("a", a.liveKey)
        assertEquals(0, a.viewers)
        assertEquals("https://example.test/avatar/b?v=1", b.avatarUrl)
        assertNull(b.viewers)
        assertNull(c.viewers)
        assertTrue(c.twitchLive)
        assertFalse(c.live)
    }

    @Test
    fun recentVodsSkipsBrokenEntries() {
        val body = """
            {"vods":["broken",{"name":"a.mp4","streamer_name":"k"},{"title":"no name"}]}
        """.trimIndent()

        val page = Parsing.recentVods(base, body)

        assertEquals(1, page.vods.size)
        assertEquals("a.mp4", page.vods.single().name)
    }

    @Test
    fun twitchBrowserFlagCountsForAdminsOnly() {
        assertTrue(Parsing.channels(base, """{"role":"admin","channels":[],"twitch_browser":true}""").offersTwitchBrowser)
        assertFalse(Parsing.channels(base, """{"role":"user","channels":[],"twitch_browser":true}""").offersTwitchBrowser)
        assertFalse(Parsing.channels(base, """{"role":"admin","channels":[]}""").offersTwitchBrowser)
    }

    @Test
    fun channelsSkipsBrokenEntries() {
        val body = """
            {"channels":["broken",{"name":"valid"},{"display_name":"no name"}]}
        """.trimIndent()

        val list = Parsing.channels(base, body).channels

        assertEquals(1, list.size)
        assertEquals("valid", list.single().name)
    }

    @Test
    fun isTermsErrorTrueForTermsBody() {
        assertTrue(
            Parsing.isTermsError("""{"ok":false,"error":"terms_acceptance_required"}"""),
        )
    }

    @Test
    fun isTermsErrorFalseForNonJson() {
        assertFalse(Parsing.isTermsError("no json"))
    }
}
