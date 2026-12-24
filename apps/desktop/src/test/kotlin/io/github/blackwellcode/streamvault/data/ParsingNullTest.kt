package io.github.blackwellcode.streamvault.data

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** JSON null must never end up as the text "null" in the UI. */
class ParsingNullTest {

    private val base = "https://example.test/".toHttpUrl()

    @Test
    fun vodWithNullFieldsUsesFallbacks() {
        val body = """
            {"vods":[{"name":"a.mp4","streamer_name":"sample_channel","title":null,
            "category":null,"thumb_url":null,"media_url":null,"chat_url":null,"size_bytes":null}]}
        """.trimIndent()

        val vod = Parsing.recentVods(base, body).vods.single()

        assertEquals("a.mp4", vod.title)
        assertEquals("", vod.category)
        assertNull(vod.sizeBytes)
        assertFalse(vod.thumbUrl.orEmpty().contains("null"))
        assertTrue(vod.thumbUrl.orEmpty().startsWith("https://example.test/"))
    }

    @Test
    fun chatChunkWithNullUserAndMessageIsSkippedOrClean() {
        val body = """
            [{"rel":1.0,"user":null,"msg":null},
             {"rel":2.0,"user":null,"msg":"hello","color":null},
             {"rel":3.0,"user":"testuser","msg":null,"event":{"text":null,"system":"testuser subscribed"}}]
        """.trimIndent()

        val list = ChatParsing.chunk(body)

        assertEquals(2, list.size)
        assertEquals("", list[0].user)
        assertEquals("hello", list[0].text)
        assertNull(list[0].color)
        assertTrue(list[1].isNotice)
        assertEquals("testuser subscribed", list[1].text)
        assertNull(list[1].noticeMessage)
        assertTrue(list.none { it.text.contains("null") || it.user == "null" })
    }

    @Test
    fun chatMessageReadingNullIsKept() {
        val list = ChatParsing.chunk("""[{"rel":1.0,"user":"null","msg":"null"}]""")

        assertEquals(1, list.size)
        assertEquals("null", list[0].text)
        assertEquals("null", list[0].user)
    }
}
