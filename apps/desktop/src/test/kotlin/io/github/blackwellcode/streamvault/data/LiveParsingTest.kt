package io.github.blackwellcode.streamvault.data

import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveParsingTest {

    private val base = "https://vault.example/"

    @Test
    fun fullReadyResponseParsesAllFields() {
        val body = """
            {
              "ok": true,
              "ready": true,
              "twitch_live": true,
              "title": "Saturday-stream",
              "game_name": "Minecraft",
              "viewer_count": 42,
              "playlist_url": "https://cdn.example/live/samplechannel/stream.m3u8"
            }
        """.trimIndent()

        val status = parseLiveReady(base, body)

        assertTrue(status.ready)
        assertEquals(true, status.twitchLive)
        assertEquals("Saturday-stream", status.title)
        assertEquals("Minecraft", status.game)
        assertEquals(42, status.viewers)
        assertEquals("https://cdn.example/live/samplechannel/stream.m3u8", status.playlistUrl)
    }

    @Test
    fun missingFieldsFallBackToDefaults() {
        val status = parseLiveReady(base, "{}")

        assertEquals(false, status.ready)
        assertNull(status.twitchLive)
        assertEquals("", status.title)
        assertEquals("", status.game)
        assertNull(status.viewers)
        assertNull(status.playlistUrl)
    }

    @Test
    fun nullFieldsAreTreatedAsEmpty() {
        val body = """
            {
              "ok": true,
              "ready": true,
              "twitch_live": null,
              "title": null,
              "game_name": null,
              "viewer_count": null,
              "playlist_url": null
            }
        """.trimIndent()

        val status = parseLiveReady(base, body)

        assertTrue(status.ready)
        assertNull(status.twitchLive)
        assertEquals("", status.title)
        assertEquals("", status.game)
        assertNull(status.viewers)
        assertNull(status.playlistUrl)
    }

    @Test
    fun okFalseForcesNotReady() {
        val status = parseLiveReady(base, """{"ok":false,"ready":true}""")

        assertEquals(false, status.ready)
    }

    @Test
    fun relativePlaylistUrlIsResolvedAgainstBase() {
        val status = parseLiveReady(base, """{"playlist_url":"live/samplechannel/stream.m3u8"}""")

        assertEquals("https://vault.example/live/samplechannel/stream.m3u8", status.playlistUrl)
    }

    @Test
    fun rootRelativePlaylistUrlIsResolvedAgainstBase() {
        val status = parseLiveReady(base, """{"playlist_url":"/live/samplechannel/stream.m3u8"}""")

        assertEquals("https://vault.example/live/samplechannel/stream.m3u8", status.playlistUrl)
    }

    @Test
    fun absolutePlaylistUrlKeepsItsHost() {
        val status = parseLiveReady(base, """{"playlist_url":"https://other.example/x/stream.m3u8"}""")

        assertEquals("https://other.example/x/stream.m3u8", status.playlistUrl)
    }

    @Test
    fun blankPlaylistUrlBecomesNull() {
        assertNull(parseLiveReady(base, """{"playlist_url":"   "}""").playlistUrl)
    }

    @Test
    fun relativePlaylistUrlWithoutValidBaseBecomesNull() {
        assertNull(parseLiveReady("no-url", """{"playlist_url":"live/samplechannel/stream.m3u8"}""").playlistUrl)
    }

    @Test
    fun gameFallsBackToGameField() {
        val withGameName = parseLiveReady(base, """{"game_name":"Retro","game":"Old"}""")
        val onlyGame = parseLiveReady(base, """{"game":"Old"}""")

        assertEquals("Retro", withGameName.game)
        assertEquals("Old", onlyGame.game)
    }

    @Test
    fun viewerCountAcceptsNumberStringAndRejectsNegatives() {
        assertEquals(7, parseLiveReady(base, """{"viewer_count":"7"}""").viewers)
        assertEquals(7, parseLiveReady(base, """{"viewer_count":7.9}""").viewers)
        assertNull(parseLiveReady(base, """{"viewer_count":-1}""").viewers)
        assertNull(parseLiveReady(base, """{"viewer_count":"many"}""").viewers)
    }

    @Test
    fun nonBooleanTwitchLiveIsNull() {
        assertNull(parseLiveReady(base, """{"twitch_live":"false"}""").twitchLive)
    }

    @Test
    fun chatParsesValidLinesSortedAndSkipsDefects() {
        val body = """
            [
              {"t":1700000003,"user":"c","msg":"third"},
              {"t":null,"user":"x","msg":"no t"},
              {"t":-1,"user":"x","msg":"negative"},
              {"t":1700000001,"user":"a","msg":"first","color":"#AABBCC",
               "badges":[{"set_id":"sub","id":"12","info":"1"}]},
              {"user":"x","msg":"t missing"},
              {"t":1700000002,"user":"x","msg":"   "},
              "broken",
              42,
              null,
              {"t":1700000000,"user":"b","event":{"text":"Alert"},"msg":"discarded"},
              {"t":1700000004,"user":"d","msg":"","event":{"text":" "}},
              {"t":1700000005,"user":"e","msg":"no color","color":"red",
               "badges":[{"set_id":"","id":"x"}]}
            ]
        """.trimIndent()

        val lines = parseLiveChat(body)

        assertEquals(listOf(1700000000.0, 1700000001.0, 1700000003.0, 1700000005.0), lines.map { it.t })
        assertEquals(listOf("Alert", "first", "third", "no color"), lines.map { it.msg })
        assertEquals(listOf("b", "a", "c", "e"), lines.map { it.user })
        assertEquals("#AABBCC", lines[1].color)
        assertEquals(listOf(ChatBadge("sub", "12", "1")), lines[1].badges)
        assertEquals(emptyList<ChatBadge>(), lines[0].badges)
        assertNull(lines[3].color)
        assertEquals(emptyList<ChatBadge>(), lines[3].badges)
    }

    @Test
    fun emptyChatArrayIsEmptyList() {
        assertTrue(parseLiveChat("[]").isEmpty())
    }

    @Test(expected = JSONException::class)
    fun chatBodyThatIsNotAnArrayThrows() {
        parseLiveChat("""{"t":1,"user":"a","msg":"x"}""")
    }

    @Test(expected = JSONException::class)
    fun readyBodyThatIsNotJsonThrows() {
        parseLiveReady(base, "broken")
    }
}
