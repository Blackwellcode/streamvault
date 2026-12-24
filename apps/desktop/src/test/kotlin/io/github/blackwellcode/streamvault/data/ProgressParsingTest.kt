package io.github.blackwellcode.streamvault.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Robust parsing of `GET /api/app/progress`. */
class ProgressParsingTest {

    @Test
    fun savedResponseReadsServerTime() {
        assertEquals(1_764_967_000L, Parsing.progressSaved("""{"ok":true,"updated_ts":1764967000}"""))
        assertEquals(0L, Parsing.progressSaved("""{"ok":true}"""))
    }

    @Test(expected = org.json.JSONException::class)
    fun savedResponseRejectsNonJson() {
        Parsing.progressSaved("<html>")
    }

    @Test
    fun parsesAllFields() {
        val body = """
            {"ok":true,"items":[
            {"channel":"k","filename":"a.mp4","position_sec":3365.2,"duration_sec":5310.0,
            "done":false,"updated_ts":1764967000}]}
        """.trimIndent()

        val items = Parsing.progressItems(body)

        assertEquals(1, items.size)
        val item = items.single()
        assertEquals("k", item.channel)
        assertEquals("a.mp4", item.filename)
        assertEquals(3365.2, item.positionSec, 0.001)
        assertEquals(5310.0, item.durationSec, 0.001)
        assertEquals(false, item.done)
        assertEquals(1_764_967_000L, item.updatedTs)
    }

    @Test
    fun parsesDoneFlag() {
        val body = """
            {"items":[{"channel":"k","filename":"a.mp4","position_sec":0,"duration_sec":600,
            "done":true,"updated_ts":5}]}
        """.trimIndent()

        val item = Parsing.progressItems(body).single()

        assertTrue(item.done)
        assertEquals(0.0, item.positionSec, 0.0)
    }

    @Test
    fun skipsItemsWithoutChannelOrFilename() {
        val body = """
            {"items":[
            {"filename":"a.mp4","position_sec":10,"updated_ts":1},
            {"channel":"k","position_sec":10,"updated_ts":1},
            {"channel":"","filename":"b.mp4","position_sec":10,"updated_ts":1},
            {"channel":"k","filename":"c.mp4","position_sec":10,"updated_ts":1}]}
        """.trimIndent()

        val items = Parsing.progressItems(body)

        assertEquals(1, items.size)
        assertEquals("c.mp4", items.single().filename)
    }

    @Test
    fun skipsUnusablePositions() {
        val body = """
            {"items":[
            {"channel":"k","filename":"a.mp4","position_sec":-3,"updated_ts":1},
            {"channel":"k","filename":"b.mp4","position_sec":12.5,"updated_ts":2}]}
        """.trimIndent()

        val items = Parsing.progressItems(body)

        assertEquals(1, items.size)
        assertEquals("b.mp4", items.single().filename)
    }

    @Test
    fun nullPositionCountsAsZero() {
        val body = """
            {"items":[{"channel":"k","filename":"a.mp4","position_sec":null,"updated_ts":1}]}
        """.trimIndent()

        val items = Parsing.progressItems(body)

        assertEquals(1, items.size)
        assertEquals(0.0, items.single().positionSec, 0.0)
    }

    @Test
    fun missingFieldsGetDefaults() {
        val body = """{"items":[{"channel":"k","filename":"a.mp4"}]}"""

        val item = Parsing.progressItems(body).single()

        assertEquals(0.0, item.positionSec, 0.0)
        assertEquals(0.0, item.durationSec, 0.0)
        assertEquals(false, item.done)
        assertEquals(0L, item.updatedTs)
    }

    @Test
    fun missingItemsArrayIsEmpty() {
        assertTrue(Parsing.progressItems("""{"ok":true}""").isEmpty())
    }
}
