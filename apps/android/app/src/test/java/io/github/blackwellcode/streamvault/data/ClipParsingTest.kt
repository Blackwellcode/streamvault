package io.github.blackwellcode.streamvault.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONException

class ClipParsingTest {

    private val goodBody = """
        {"job_id":"j1","status":"queued","message":"","streamer":"s1","clip_filename":"vid.mp4","media_url":"/rel/path","duration_sec":12.5}
    """.trimIndent()

    private val withJobIdBody = """
        {"job_id":"j2","status":"done","message":"ok","streamer":"s2","clip_filename":"vid2.mp4","media_url":"/other","duration_sec":20.0}
    """.trimIndent()

    private val idBody = """
        {"id":"j3","status":"error","message":"fail","streamer":"s3","clip_filename":"vid3.mp4","media_url":"/third","duration_sec":0}
    """.trimIndent()

    @Test
    fun job_withQueuedStatus() {
        val job = ClipParsing.job(goodBody)
        assertEquals("j1", job.id)
        assertEquals(ClipStatus.QUEUED, job.status)
        assertEquals("", job.message)
        assertEquals("s1", job.streamer)
        assertEquals("vid.mp4", job.clipFilename)
        assertEquals("/rel/path", job.mediaUrl)
        assertEquals(12.5, job.durationSec!!, 0.0)
    }

    @Test
    fun job_withDoneStatus() {
        val job = ClipParsing.job(withJobIdBody)
        assertEquals("j2", job.id)
        assertEquals(ClipStatus.DONE, job.status)
    }

    @Test
    fun job_withErrorStatus() {
        val job = ClipParsing.job(idBody)
        assertEquals("j3", job.id)
        assertEquals(ClipStatus.ERROR, job.status)
    }

    @Test
    fun job_unknownStatus_returnsRUNNING() {
        val body = """{"id":"x","status":"processing","message":"m","streamer":"s","clip_filename":"f.mp4","media_url":"/u","duration_sec":1}"""
        val job = ClipParsing.job(body)
        assertEquals(ClipStatus.RUNNING, job.status)
    }

    @Test
    fun job_usesJobIdWhenIdMissing() {
        val body = """{"job_id":"j4","status":"queued","message":"m","streamer":"s","clip_filename":"f.mp4","media_url":"/v","duration_sec":1}"""
        val job = ClipParsing.job(body)
        assertEquals("j4", job.id)
    }

    @Test(expected = JSONException::class)
    fun job_missingId_throws() {
        ClipParsing.job("{}")
    }

    @Test(expected = JSONException::class)
    fun job_brokenJson_throws() {
        ClipParsing.job("not json")
    }

    @Test
    fun job_mediaUrl_relative_startingSlash_kept() {
        val body = """{"id":"j5","status":"done","message":"m","streamer":"s","clip_filename":"f.mp4","media_url":"/valid/path.mp4","duration_sec":1}"""
        val job = ClipParsing.job(body)
        assertEquals("/valid/path.mp4", job.mediaUrl)
    }

    @Test
    fun job_mediaUrl_doubleSlash_isNull() {
        val body = """{"id":"j6","status":"done","message":"m","streamer":"s","clip_filename":"f.mp4","media_url":"//evil","duration_sec":1}"""
        val job = ClipParsing.job(body)
        assertNull(job.mediaUrl)
    }

    @Test
    fun job_mediaUrl_absoluteNoSlash_isNull() {
        val body = """{"id":"j7","status":"done","message":"m","streamer":"s","clip_filename":"f.mp4","media_url":"http://example.com","duration_sec":1}"""
        val job = ClipParsing.job(body)
        assertNull(job.mediaUrl)
    }

    @Test
    fun job_mediaUrl_null_isNull() {
        val body = """{"id":"j8","status":"done","message":"m","streamer":"s","clip_filename":"f.mp4","duration_sec":1}"""
        val job = ClipParsing.job(body)
        assertNull(job.mediaUrl)
    }

    @Test
    fun job_duration_secNumber() {
        val body = """{"id":"j9","status":"done","message":"m","streamer":"s","clip_filename":"f.mp4","media_url":"/u","duration_sec":42.0}"""
        val job = ClipParsing.job(body)
        assertEquals(42.0, job.durationSec!!, 0.0)
    }

    @Test
    fun job_duration_secNull() {
        val body = """{"id":"j10","status":"done","message":"m","streamer":"s","clip_filename":"f.mp4","media_url":"/u"}"""
        val job = ClipParsing.job(body)
        assertNull(job.durationSec)
    }

    @Test
    fun job_messageMissing_isEmpty() {
        val body = """{"id":"j11","status":"done","streamer":"s","clip_filename":"f.mp4","media_url":"/u","duration_sec":1}"""
        val job = ClipParsing.job(body)
        assertEquals("", job.message)
    }

    @Test
    fun job_streamerMissing_isEmpty() {
        val body = """{"id":"j12","status":"done","message":"m","clip_filename":"f.mp4","media_url":"/u","duration_sec":1}"""
        val job = ClipParsing.job(body)
        assertEquals("", job.streamer)
    }

    @Test
    fun job_clipFilenameEmpty_isNull() {
        val body = """{"id":"j13","status":"done","message":"m","streamer":"s","clip_filename":"","media_url":"/u","duration_sec":1}"""
        val job = ClipParsing.job(body)
        assertNull(job.clipFilename)
    }

    @Test
    fun errorMessage_hasMessage_returnsMessage() {
        val body = """{"message":"all good","error":"none"}"""
        val result = ClipParsing.errorMessage(body)
        assertEquals("all good", result)
    }

    @Test
    fun errorMessage_noMessageHasError_returnsError() {
        val body = """{"error":"auth failed"}"""
        val result = ClipParsing.errorMessage(body)
        assertEquals("auth failed", result)
    }

    @Test
    fun errorMessage_neither_returnsNull() {
        val body = """{}"""
        val result = ClipParsing.errorMessage(body)
        assertNull(result)
    }

    @Test
    fun errorMessage_brokenJson_returnsNull() {
        val result = ClipParsing.errorMessage("not json")
        assertNull(result)
    }

    @Test
    fun safeDisplayName_null_returnsDefault() {
        val result = ClipFiles.safeDisplayName(null, 12345L)
        assertEquals("StreamVault_Clip_12345.mp4", result)
    }

    @Test
    fun safeDisplayName_empty_returnsDefault() {
        val result = ClipFiles.safeDisplayName("", 12345L)
        assertEquals("StreamVault_Clip_12345.mp4", result)
    }

    @Test
    fun safeDisplayName_withPath_extractsFilename() {
        val result = ClipFiles.safeDisplayName("/some/path/vid.mp4", 12345L)
        assertEquals("vid.mp4", result)
    }

    @Test
    fun safeDisplayName_specialChars_replaced() {
        val result = ClipFiles.safeDisplayName("vid@#$%name.mp4", 12345L)
        assertEquals("vid____name.mp4", result)
    }

    @Test
    fun safeDisplayName_mp4Ending_appended() {
        val result = ClipFiles.safeDisplayName("vid", 12345L)
        assertEquals("vid.mp4", result)
    }

    @Test
    fun safeDisplayName_max120Chars_truncated() {
        val longName = "a".repeat(130) + ".mp4"
        val result = ClipFiles.safeDisplayName(longName, 12345L)
        assertTrue(result.length <= 120)
        assertTrue(result.endsWith(".mp4"))
    }

    @Test
    fun safeDisplayName_leadingDot_removed() {
        val result = ClipFiles.safeDisplayName(".hidden.mp4", 12345L)
        assertEquals("hidden.mp4", result)
    }

    @Test
    fun safeDisplayName_umlauts_replaced() {
        val result = ClipFiles.safeDisplayName("víðéo.mp4", 12345L)
        assertEquals("v___o.mp4", result)
    }
}
