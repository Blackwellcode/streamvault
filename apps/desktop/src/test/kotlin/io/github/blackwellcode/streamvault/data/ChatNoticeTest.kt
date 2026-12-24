package io.github.blackwellcode.streamvault.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatNoticeTest {

    @Test
    fun twitchKindWinsOverText() {
        assertEquals(NoticeKind.Sub, classifyNotice("resub", "irgendwas"))
        assertEquals(NoticeKind.Gift, classifyNotice("submysterygift", ""))
        assertEquals(NoticeKind.Raid, classifyNotice("RAID", ""))
        assertEquals(NoticeKind.Streak, classifyNotice("viewermilestone", ""))
        assertEquals(NoticeKind.Announcement, classifyNotice("announcement", ""))
    }

    @Test
    fun unknownKindFallsBackToKeywords() {
        assertEquals(NoticeKind.Raid, classifyNotice("unbekannt", "12 Zuschauer kommen per Raid"))
        assertEquals(NoticeKind.Other, classifyNotice("unbekannt", "Etwas anderes"))
    }

    @Test
    fun keywordsGermanAndEnglish() {
        assertEquals(NoticeKind.Gift, classifyNotice(null, "testuser verschenkt 5 Abos an die Community"))
        assertEquals(NoticeKind.Gift, classifyNotice(null, "testuser gifted a Tier 1 sub"))
        assertEquals(NoticeKind.Sub, classifyNotice(null, "testuser hat abonniert"))
        assertEquals(NoticeKind.Sub, classifyNotice(null, "testuser subscribed for 7 months, currently on a 3 month streak"))
        assertEquals(NoticeKind.Streak, classifyNotice(null, "testuser hat 5 Streams in Folge geschaut"))
        assertEquals(NoticeKind.Streak, classifyNotice(null, "testuser watched 10 consecutive streams"))
        assertEquals(NoticeKind.Announcement, classifyNotice("", "Ankündigung: morgen früher"))
        assertEquals(NoticeKind.Other, classifyNotice(null, "Langsamer Modus ist an"))
    }

    @Test
    fun keywordsNeedWordStart() {
        assertEquals(NoticeKind.Other, classifyNotice(null, "Niemand ist afraid"))
        assertEquals(NoticeKind.Other, classifyNotice(null, "Neue series ab morgen"))
        assertEquals(NoticeKind.Other, classifyNotice(null, "Heute primetime-Stream"))
        assertEquals(NoticeKind.Sub, classifyNotice(null, "testuser nutzt Prime"))
        assertEquals(NoticeKind.Sub, classifyNotice(null, "Danke für 3 Abos"))
        assertEquals(NoticeKind.Streak, classifyNotice(null, "Neue Serie: 4 Streams"))
        assertEquals(NoticeKind.Raid, classifyNotice(null, "testuser raided mit 20 Leuten"))
    }

    @Test
    fun vodChunkCarriesKindAndOwnMessage() {
        val body = """
            [{"rel":3.0,"user":"testuser","msg":"danke fürs Streamen",
              "event":{"type":"notice","kind":"resub","text":"testuser hat seit 7 Monaten abonniert"}},
             {"rel":4.0,"user":"testuser","msg":"",
              "event":{"type":"notice","system":"testuser hat 5 Streams in Folge geschaut"}},
             {"rel":5.0,"user":"testuser","msg":"normal"}]
        """.trimIndent()
        val list = ChatParsing.chunk(body)
        assertEquals(3, list.size)
        assertEquals(NoticeKind.Sub, list[0].noticeKind)
        assertEquals("danke fürs Streamen", list[0].noticeMessage)
        assertEquals("testuser hat 5 Streams in Folge geschaut", list[1].text)
        assertEquals(NoticeKind.Streak, list[1].noticeKind)
        assertNull(list[1].noticeMessage)
        assertNull(list[2].noticeKind)
        assertNull(list[2].noticeMessage)
    }

    @Test
    fun liveLineCarriesKindAndOwnMessage() {
        val line = parseLiveChat(
            """[{"t":5,"user":"testuser","msg":" hallo ","event":{"kind":"subgift","text":"testuser verschenkt ein Abo"}}]""",
        ).single()
        assertEquals("testuser verschenkt ein Abo", line.msg)
        assertEquals(NoticeKind.Gift, line.noticeKind)
        assertEquals("hallo", line.noticeMessage)
    }

    @Test
    fun moderationTypes() {
        assertEquals(NoticeKind.Ban, classifyModeration("ban"))
        assertEquals(NoticeKind.Timeout, classifyModeration(" Timeout "))
        assertEquals(NoticeKind.Deleted, classifyModeration("delete"))
        assertEquals(NoticeKind.Cleared, classifyModeration("clear"))
        assertNull(classifyModeration("notice"))
        assertNull(classifyModeration(null))
    }
}
