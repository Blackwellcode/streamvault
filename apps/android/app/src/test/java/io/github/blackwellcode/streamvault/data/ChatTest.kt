package io.github.blackwellcode.streamvault.data

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** JVM tests for chat parsing, message segments, chat timeline, and chat calls in [StreamVaultClient]. */
class ChatTest {

    private lateinit var server: MockWebServer
    private lateinit var client: StreamVaultClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val jar = SessionCookieJar(server.hostName, InMemoryCookieStorage(), requireHttps = false)
        client = StreamVaultClient(baseUrl = server.url("/"), cookieJar = jar, logError = { _, _ -> })
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun enqueue(code: Int, body: String = "", vararg headers: Pair<String, String>) {
        val builder = MockResponse.Builder().code(code)
        if (body.isNotEmpty()) builder.body(body)
        for ((name, value) in headers) builder.addHeader(name, value)
        server.enqueue(builder.build())
    }

    private fun msg(
        rel: Double,
        text: String = "hello",
        emotes: List<ChatEmote> = emptyList(),
    ) = ChatMessage(relSec = rel, user = "testuser", text = text, color = null, emotes = emotes)

    // ---- ChatParsing.meta ----

    @Test
    fun metaEmptyListMeansNoChat() = runTest {
        assertEquals(0, ChatParsing.meta("[]").totalChunks)
        server.enqueue(MockResponse.Builder().code(200).body("[]").build())
        val answer = client.chatMeta(server.url("/chat/demo_channel/a.json").toString())
        assertEquals(0, (answer as ApiResult.Ok).value.totalChunks)
    }

    @Test
    fun metaOkReturnsValues() {
        val body = """{"ok":true,"chunk_duration":600,"format":2,"total_chunks":3,"total_messages":42}"""
        assertEquals(ChatMeta(chunkDurationSec = 600, totalChunks = 3, totalMessages = 42), ChatParsing.meta(body))
    }

    @Test
    fun metaOkFalseReturnsNoChunks() {
        val meta = ChatParsing.meta("""{"ok":false,"error":"no chat","total_chunks":0}""")
        assertEquals(0, meta.totalChunks)
        assertEquals(0, meta.totalMessages)
    }

    @Test
    fun metaZeroDurationIsClampedToAtLeastOne() {
        val body = """{"ok":true,"chunk_duration":0,"total_chunks":2,"total_messages":5}"""
        assertEquals(1, ChatParsing.meta(body).chunkDurationSec)
    }

    // ---- ChatParsing.chunk ----

    @Test
    fun chunkSortsByRelAndDropsInvalidEntries() {
        val body = """
            [
              {"rel":12.5,"user":"testuser","msg":"late"},
              {"user":"testuser","msg":"no rel"},
              {"rel":-1.0,"user":"testuser","msg":"negative"},
              {"rel":3.0,"msg":"","event":null},
              {"rel":4.0,"user":"testuser","msg":"early"}
            ]
        """.trimIndent()
        val list = ChatParsing.chunk(body)
        assertEquals(listOf(4.0, 12.5), list.map { it.relSec })
        assertEquals(listOf("early", "late"), list.map { it.text })
    }

    @Test
    fun chunkValidatesColor() {
        val body = """
            [
              {"rel":1.0,"msg":"a","color":"red"},
              {"rel":2.0,"msg":"b","color":"#12345"},
              {"rel":3.0,"msg":"c","color":"#A1b2C3"},
              {"rel":4.0,"msg":"d"}
            ]
        """.trimIndent()
        val list = ChatParsing.chunk(body)
        assertEquals(listOf(null, null, "#A1b2C3", null), list.map { it.color })
    }

    @Test
    fun chunkEventTextBecomesNoticeWithoutEmotes() {
        val body = """
            [{"rel":12.5,"user":"testuser","msg":"hello Kappa","color":"#FF0000",
              "emotes":[{"id":"25","start":6,"end":10}],"badges":[],
              "event":{"type":"notice","text":"testuser subscribed"}}]
        """.trimIndent()
        val list = ChatParsing.chunk(body)
        assertEquals(1, list.size)
        val m = list[0]
        assertTrue(m.isNotice)
        assertEquals("testuser subscribed", m.text)
        assertTrue(m.emotes.isEmpty())
        assertEquals("#FF0000", m.color)
    }

    @Test
    fun chunkParsesBadgesWithOptionalInfo() {
        val body = """
            [{"rel":1.0,"msg":"hello","badges":[
              {"set_id":"moderator","id":"1"},
              {"set_id":"subscriber","id":"12","info":"7"}
            ]}]
        """.trimIndent()
        val badges = ChatParsing.chunk(body).single().badges
        assertEquals(
            listOf(ChatBadge("moderator", "1", null), ChatBadge("subscriber", "12", "7")),
            badges,
        )
    }

    @Test
    fun chunkDropsInvalidBadgeParts() {
        val longId = "a".repeat(65)
        val body = """
            [{"rel":1.0,"msg":"hello","badges":[
              {"set_id":"../x","id":"1"},
              {"set_id":"moderator","id":"../x"},
              {"set_id":"$longId","id":"1"},
              {"set_id":"vip","id":"1"}
            ]}]
        """.trimIndent()
        assertEquals(listOf(ChatBadge("vip", "1", null)), ChatParsing.chunk(body).single().badges)
    }

    @Test
    fun chunkKeepsAtMost24Badges() {
        val items = (1..30).joinToString(",") { """{"set_id":"vip","id":"$it"}""" }
        val body = """[{"rel":1.0,"msg":"hello","badges":[$items]}]"""
        assertEquals(24, ChatParsing.chunk(body).single().badges.size)
    }

    @Test
    fun chunkNoticeHasNoBadges() {
        val body = """
            [{"rel":1.0,"user":"testuser","msg":"",
              "badges":[{"set_id":"moderator","id":"1"}],
              "event":{"type":"notice","text":"testuser subscribed"}}]
        """.trimIndent()
        assertTrue(ChatParsing.chunk(body).single().badges.isEmpty())
    }

    @Test
    fun chunkDropsInvalidEmotes() {
        val body = """
            [{"rel":1.0,"msg":"hello Kappa","emotes":[
              {"id":"../x","start":0,"end":4},
              {"id":"25","start":8,"end":6},
              {"id":"25","start":6,"end":10}
            ]}]
        """.trimIndent()
        val emotes = ChatParsing.chunk(body).single().emotes
        assertEquals(listOf(ChatEmote("25", 6, 10)), emotes)
    }

    // ---- ChatMessage.segments ----

    @Test
    fun segmentsWithoutEmotesIsSingleText() {
        assertEquals(listOf(ChatMessage.Segment.Text("hello Kappa")), msg(1.0, "hello Kappa").segments())
    }

    @Test
    fun segmentsSplitsSingleEmote() {
        val m = msg(1.0, "hello Kappa", listOf(ChatEmote("25", 6, 10)))
        assertEquals(
            listOf(
                ChatMessage.Segment.Text("hello "),
                ChatMessage.Segment.Emote(ChatEmote("25", 6, 10), "Kappa"),
            ),
            m.segments(),
        )
    }

    @Test
    fun segmentsEmoteAtStart() {
        val m = msg(1.0, "Kappa", listOf(ChatEmote("25", 0, 4)))
        assertEquals(listOf(ChatMessage.Segment.Emote(ChatEmote("25", 0, 4), "Kappa")), m.segments())
    }

    @Test
    fun segmentsEmoteAtEnd() {
        val m = msg(1.0, "hi Kappa", listOf(ChatEmote("25", 3, 7)))
        assertEquals(
            listOf(
                ChatMessage.Segment.Text("hi "),
                ChatMessage.Segment.Emote(ChatEmote("25", 3, 7), "Kappa"),
            ),
            m.segments(),
        )
    }

    @Test
    fun segmentsTwoEmotes() {
        val m = msg(1.0, "Kappa Keepo", listOf(ChatEmote("25", 0, 4), ChatEmote("1902", 6, 10)))
        assertEquals(
            listOf(
                ChatMessage.Segment.Emote(ChatEmote("25", 0, 4), "Kappa"),
                ChatMessage.Segment.Text(" "),
                ChatMessage.Segment.Emote(ChatEmote("1902", 6, 10), "Keepo"),
            ),
            m.segments(),
        )
    }

    @Test
    fun segmentsOverlappingEmoteIsIgnored() {
        val m = msg(1.0, "hello Kappa", listOf(ChatEmote("25", 6, 10), ChatEmote("1902", 8, 10)))
        assertEquals(
            listOf(
                ChatMessage.Segment.Text("hello "),
                ChatMessage.Segment.Emote(ChatEmote("25", 6, 10), "Kappa"),
            ),
            m.segments(),
        )
    }

    @Test
    fun segmentsEmoteEndOutsideTextIsIgnored() {
        val m = msg(1.0, "abc", listOf(ChatEmote("25", 1, 5)))
        assertEquals(listOf(ChatMessage.Segment.Text("abc")), m.segments())
    }

    @Test
    fun segmentsCountsEmojiAsOneCodepoint() {
        // "🔥 Kappa": emoji = code point 0, space = 1, Kappa = 2..6.
        val m = msg(1.0, "🔥 Kappa", listOf(ChatEmote("25", 2, 6)))
        assertEquals(
            listOf(
                ChatMessage.Segment.Text("🔥 "),
                ChatMessage.Segment.Emote(ChatEmote("25", 2, 6), "Kappa"),
            ),
            m.segments(),
        )
    }

    // ---- ChatTimeline ----

    private fun timeline(totalChunks: Int = 3) = ChatTimeline(ChatMeta(600, totalChunks, 42))

    @Test
    fun timelineChunkIndexBounds() {
        val t = timeline()
        assertEquals(0, t.chunkIndex(0.0))
        assertEquals(0, t.chunkIndex(599.9))
        assertEquals(1, t.chunkIndex(600.0))
        assertEquals(2, t.chunkIndex(5000.0))
    }

    @Test
    fun timelineWantedInitial() {
        val t = timeline()
        assertEquals(listOf(0), t.wanted(10.0))
        assertEquals(listOf(0), t.wanted(100.0))
        assertTrue(ChatTimeline(ChatMeta(600, 0, 0)).wanted(10.0).isEmpty())
    }

    @Test
    fun timelineWantedIncludesPreviousChunk() {
        assertEquals(listOf(1, 0), timeline().wanted(650.0))
    }

    @Test
    fun timelineWantedPrefetchesNextNearEndOfChunk() {
        assertEquals(listOf(1, 0, 2), timeline().wanted(1150.0))
    }

    @Test
    fun timelineWantedContainsLoadedAndPreviousButNoNonexistentChunk() {
        assertEquals(listOf(1, 0), timeline(totalChunks = 2).wanted(1100.0))
        val three = timeline().wanted(1100.0)
        assertTrue(three.contains(1))
        assertTrue(three.contains(0))
        assertFalse(three.contains(3))
    }

    @Test
    fun timelineWantedOnLastChunkWithoutNext() {
        assertEquals(listOf(2, 1), timeline().wanted(1700.0))
    }

    @Test
    fun timelineVisibleOnlyUptoPositionOldestFirst() {
        val t = timeline()
        t.put(1, listOf(msg(601.0, "a"), msg(650.0, "b"), msg(700.0, "c")))
        assertEquals(listOf("a", "b"), t.visible(650.0).map { it.text })
    }

    @Test
    fun timelineVisibleLimitKeepsNewest() {
        val t = timeline()
        t.put(0, listOf(msg(1.0, "a"), msg(2.0, "b"), msg(3.0, "c")))
        assertEquals(listOf("b", "c"), t.visible(10.0, limit = 2).map { it.text })
    }

    @Test
    fun timelineVisibleAcrossChunkBoundary() {
        val t = timeline()
        t.put(0, listOf(msg(1.0, "a"), msg(2.0, "b")))
        t.put(1, listOf(msg(601.0, "c"), msg(620.0, "d")))
        assertEquals(listOf("a", "b", "c", "d"), t.visible(700.0).map { it.text })
        assertEquals(listOf("b", "c", "d"), t.visible(700.0, limit = 3).map { it.text })
    }

    @Test
    fun timelineVisibleMissingPreviousChunkYieldsOnlyCurrent() {
        val t = timeline()
        t.put(1, listOf(msg(601.0, "a"), msg(620.0, "b")))
        assertEquals(listOf("a", "b"), t.visible(650.0).map { it.text })
    }

    @Test
    fun timelineRetainOnlyDropsOtherChunks() {
        val t = timeline()
        t.put(0, listOf(msg(1.0)))
        t.put(1, listOf(msg(601.0)))
        t.put(2, listOf(msg(1201.0)))
        t.retainOnly(listOf(1))
        assertTrue(t.has(1))
        assertFalse(t.has(0))
        assertFalse(t.has(2))
    }

    // ---- StreamVaultClient ----

    @Test
    fun chatMetaAppendsMetaQuery() = runTest {
        enqueue(200, """{"ok":true,"chunk_duration":600,"format":2,"total_chunks":3,"total_messages":42}""")
        val chatUrl = server.url("/chat/vod/samplechannel/file.mp4").toString()

        val result = client.chatMeta(chatUrl)

        assertTrue(result is ApiResult.Ok)
        assertEquals(ChatMeta(600, 3, 42), (result as ApiResult.Ok).value)
        val request = server.takeRequest()
        assertEquals("/chat/vod/samplechannel/file.mp4", request.url.encodedPath)
        assertEquals("1", request.url.queryParameter("meta"))
    }

    @Test
    fun chatChunkAppendsChunkQueryAndSorts() = runTest {
        enqueue(
            200,
            """[
              {"rel":12.5,"user":"testuser","msg":"late","color":"#FF0000",
               "emotes":[{"id":"25","start":6,"end":10}]},
              {"rel":3.0,"user":"testuser","msg":"early"}
            ]""",
        )
        val chatUrl = server.url("/chat/vod/samplechannel/file.mp4").toString()

        val result = client.chatChunk(chatUrl, 2)

        assertTrue(result is ApiResult.Ok)
        val list = (result as ApiResult.Ok<List<ChatMessage>>).value
        assertEquals(listOf(3.0, 12.5), list.map { it.relSec })
        assertEquals("early", list[0].text)
        val request = server.takeRequest()
        assertEquals("2", request.url.queryParameter("chunk"))
        assertEquals("/chat/vod/samplechannel/file.mp4", request.url.encodedPath)
    }

    @Test
    fun chatRedirectToLoginIsLoggedOut() = runTest {
        enqueue(302, "", "Location" to "/login")
        val result = client.chatMeta(server.url("/chat/vod/samplechannel/file.mp4").toString())
        assertEquals(ApiResult.LoggedOut, result)
    }

    @Test
    fun chatBrokenJsonIsServerError() = runTest {
        enqueue(200, "broken")
        val result = client.chatChunk(server.url("/chat/vod/samplechannel/file.mp4").toString(), 0)
        assertEquals(ApiResult.ServerError(200), result)
    }

    @Test
    fun chatInvalidUrlIsNotFoundWithoutRequest() = runTest {
        val result = client.chatMeta("no url")
        assertEquals(ApiResult.NotFound, result)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun chatBadgesMergesGlobalAndChannelWithChannelPriority() = runTest {
        enqueue(
            200,
            """{"available":true,"badges":[
              {"set_id":"subscriber","id":"1","image_url_1x":"/chat/badge-assets/subscriber/1/1x.png"}
            ]}""",
        )
        enqueue(
            200,
            """{"available":true,"badges":[
              {"set_id":"subscriber","id":"1","image_url_1x":"/chat/badge-assets/subscriber/1/2x.png"}
            ]}""",
        )

        val result = client.chatBadges("testchannel")

        assertTrue(result is ApiResult.Ok)
        val badges = (result as ApiResult.Ok<ChatBadges>).value
        assertEquals(
            server.url("/chat/badge-assets/subscriber/1/2x.png").toString(),
            badges.imageFor(ChatBadge("subscriber", "1")),
        )
        assertEquals("/chat/badges/_global", server.takeRequest().url.encodedPath)
        assertEquals("/chat/badges/testchannel", server.takeRequest().url.encodedPath)
    }

    // ---- chatKeys ----

    @Test
    fun chatKeysStayStableWhenWindowSlides() {
        val window = listOf(msg(1.0, "a"), msg(2.0, "b"), msg(3.0, "c"))
        val slid = window.drop(1) + msg(4.0, "d")
        val before = chatKeys(window)
        val after = chatKeys(slid)
        assertEquals(before.drop(1), after.dropLast(1))
    }

    @Test
    fun chatKeysAreUniqueForIdenticalMessages() {
        val keys = chatKeys(listOf(msg(5.0, "same"), msg(5.0, "same"), msg(5.0, "different")))
        assertEquals(3, keys.toSet().size)
    }

    @Test
    fun emoteIdWithNonAsciiLetterIsDropped() {
        val body = """[{"rel":1.0,"user":"testuser","msg":"ab","emotes":[{"id":"äx","start":0,"end":1}]}]"""
        assertTrue(ChatParsing.chunk(body).single().emotes.isEmpty())
    }

    @Test
    fun chunkBanEventIsModerationNotice() {
        val m = ChatParsing.chunk("""[{"rel":1.0,"user":"testuser","msg":"testuser was banned","event":{"type":"ban"}}]""").single()
        assertTrue(m.isNotice)
        assertEquals(NoticeKind.Ban, m.noticeKind)
        assertEquals("testuser was banned", m.text)
    }
}
