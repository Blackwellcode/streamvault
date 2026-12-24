package io.github.blackwellcode.streamvault.desktop.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class StreamInfoParsingTest {

    private val zone = ZoneId.of("Europe/Berlin")
    private val startedAt = Instant.parse("2026-12-08T09:00:00Z")

    private val expected = StreamInfo(
        title = "T",
        game = "G",
        viewers = 1234,
        startedAt = startedAt,
        live = true,
        recording = true,
    )

    @Test
    fun fullResponseParsesAllFields() {
        val body = """
            {"ok":true,"stream":{"title":"T","game_name":"G","viewer_count":1234,
             "started_at":"2026-12-08T09:00:00Z","is_live":true,"recording":true}}
        """.trimIndent()
        assertEquals(expected, StreamInfoParsing.parse(body, zone))
    }

    @Test
    fun okFalseYieldsNull() {
        assertNull(StreamInfoParsing.parse("""{"ok":false,"stream":{}}""", zone))
    }

    @Test
    fun missingOkYieldsNull() {
        assertNull(StreamInfoParsing.parse("""{"stream":{}}""", zone))
    }

    @Test
    fun missingStreamYieldsNull() {
        assertNull(StreamInfoParsing.parse("""{"ok":true}""", zone))
    }

    @Test
    fun nullViewerCountYieldsNull() {
        assertNull(viewersOf("""{"title":"T","game_name":"G","viewer_count":null,"started_at":"2026-12-08T09:00:00Z"}"""))
    }

    @Test
    fun negativeViewerCountYieldsNull() {
        assertNull(viewersOf("""{"title":"T","game_name":"G","viewer_count":-5,"started_at":"2026-12-08T09:00:00Z"}"""))
    }

    @Test
    fun nullTitleBecomesEmptyString() {
        val info = StreamInfoParsing.parse(
            """{"ok":true,"stream":{"title":null,"game_name":"G","viewer_count":1,"started_at":"2026-12-08T09:00:00Z"}}""",
            zone,
        )
        assertNotNull(info)
        assertEquals("", info!!.title)
    }

    @Test
    fun missingStartedAtYieldsNull() {
        assertNull(
            StreamInfoParsing.parse(
                """{"ok":true,"stream":{"title":"T","game_name":"G","viewer_count":1}}""",
                zone,
            )?.startedAt
        )
    }

    @Test
    fun isoWithZIsParsed() {
        assertEquals(startedAt, StreamInfoParsing.parseInstant("2026-12-08T09:00:00Z", zone))
    }

    @Test
    fun isoWithOffsetIsConvertedToUtc() {
        assertEquals(Instant.parse("2026-12-08T08:00:00Z"), StreamInfoParsing.parseInstant("2026-12-08T09:00:00+01:00", zone))
    }

    @Test
    fun isoWithoutZoneIsReadAsLocalTime() {
        assertEquals(Instant.parse("2026-12-08T08:00:00Z"), StreamInfoParsing.parseInstant("2026-12-08T09:00:00", zone))
    }

    @Test
    fun spaceInsteadOfTIsAccepted() {
        assertEquals(startedAt, StreamInfoParsing.parseInstant("2026-12-08 09:00:00Z", zone))
    }

    @Test
    fun unixSecondsAsNumber() {
        assertEquals(startedAt, StreamInfoParsing.parseInstant(startedAt.epochSecond.toDouble(), zone))
    }

    @Test
    fun unixSecondsAsString() {
        assertEquals(startedAt, StreamInfoParsing.parseInstant(startedAt.epochSecond.toString(), zone))
    }

    @Test
    fun millisecondsAbove1e11AreInterpretedAsMilliseconds() {
        assertEquals(startedAt, StreamInfoParsing.parseInstant(startedAt.toEpochMilli().toDouble(), zone))
    }

    @Test
    fun emptyOrBlankTextIsNull() {
        assertNull(StreamInfoParsing.parseInstant("", zone))
        assertNull(StreamInfoParsing.parseInstant("   ", zone))
    }

    @Test
    fun nonIsoTextIsNull() {
        assertNull(StreamInfoParsing.parseInstant("abc", zone))
    }

    @Test
    fun zeroAndNegativeEpochAreNull() {
        assertNull(StreamInfoParsing.parseInstant(0.0, zone))
        assertNull(StreamInfoParsing.parseInstant(-42.0, zone))
    }

    @Test
    fun nullAndJsonNullAreNull() {
        assertNull(StreamInfoParsing.parseInstant(null, zone))
        assertNull(StreamInfoParsing.parseInstant(org.json.JSONObject.NULL, zone))
    }

    private fun viewersOf(stream: String) =
        StreamInfoParsing.parse("""{"ok":true,"stream":$stream}""", zone)?.viewers
}
