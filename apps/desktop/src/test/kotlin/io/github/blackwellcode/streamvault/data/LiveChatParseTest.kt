package io.github.blackwellcode.streamvault.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveChatParseTest {
    @Test
    fun parsesEmotesAndBadges() {
        val line = parseLiveChat("""[{"t":1.0,"user":"sample_user","msg":"Hi!","emotes":[{"id":"abc_1","start":0,"end":1}],"badges":[{"set_id":"subscriber","id":"2"}]}]""").single()
        assertEquals(listOf(ChatEmote("abc_1", 0, 1)), line.emotes)
        assertEquals(listOf(ChatBadge("subscriber", "2")), line.badges)
        assertFalse(line.isNotice)
    }

    @Test
    fun eventTextIsNoticeWithoutEmotesOrBadges() {
        val line = parseLiveChat("""[{"t":2,"user":"sample_user","msg":"","event":{"text":"An invented notice"},"emotes":[{"id":"abc","start":0,"end":0}],"badges":[{"set_id":"subscriber","id":"1"}]}]""").single()
        assertEquals("An invented notice", line.msg)
        assertTrue(line.isNotice)
        assertTrue(line.emotes.isEmpty())
        assertTrue(line.badges.isEmpty())
    }

    @Test
    fun invalidEmoteIdsAreDropped() {
        val line = parseLiveChat("""[{"t":3,"user":"sample_user","msg":"x","emotes":[{"id":"valid_1","start":0,"end":0},{"id":"invalid-id","start":0,"end":0}]}]""").single()
        assertEquals(listOf(ChatEmote("valid_1", 0, 0)), line.emotes)
    }

    @Test
    fun banEventIsModerationNotice() {
        val line = parseLiveChat("""[{"t":5,"user":"testuser","msg":"testuser was banned","event":{"type":"ban"}}]""").single()
        assertTrue(line.isNotice)
        assertEquals(NoticeKind.Ban, line.noticeKind)
        assertEquals("testuser was banned", line.msg)
        assertEquals(null, line.noticeMessage)
    }

    @Test
    fun timeoutAndDeleteEvents() {
        val lines = parseLiveChat("""[{"t":6,"user":"a","msg":"a was timed out for 10m","event":{"type":"timeout","seconds":600}},{"t":7,"user":"b","msg":"message from b was deleted: hi","event":{"type":"delete"}},{"t":8,"user":"","msg":"chat was cleared","event":{"type":"clear"}}]""")
        assertEquals(listOf(NoticeKind.Timeout, NoticeKind.Deleted, NoticeKind.Cleared), lines.map { it.noticeKind })
    }
}
