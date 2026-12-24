package io.github.blackwellcode.streamvault.data

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerClipParsingTest {
    private val base = "https://vault.example.com/".toHttpUrl()

    @Test fun parsesClipAndResolvesThumbnail() {
        val result = ClipParsing.serverClips(
            base,
            """{"can_delete":true,"clips":[{"channel":"beta","display_name":"Beta","name":"beta.mp4","title":"Clip","duration_sec":30.0,"recorded_ts":1764928800.0,"size_bytes":1024,"thumb_url":"/thumb/beta/beta.mp4","media_url":"/clip/media/beta/beta.mp4"}]}""",
        )
        assertTrue(result.canDelete)
        val clip = result.clips.single()
        assertEquals("beta", clip.channel)
        assertEquals("Beta", clip.displayName)
        assertEquals("Clip", clip.title)
        assertEquals(30.0, clip.durationSec, 0.0)
        assertEquals(1764928800.0, clip.recordedTs, 0.0)
        assertEquals(1024L, clip.sizeBytes)
        assertEquals("https://vault.example.com/thumb/beta/beta.mp4", clip.thumbUrl)
        assertEquals("/clip/media/beta/beta.mp4", clip.mediaPath)
    }

    @Test fun missingOptionalFieldsUseDefaults() {
        val result = ClipParsing.serverClips(base, """{"clips":[{"channel":"c","name":"n.mp4","media_url":"/m","title":""}]}""")
        assertEquals(false, result.canDelete)
        val clip = result.clips.single()
        assertEquals("c", clip.displayName)
        assertEquals("n.mp4", clip.title)
        assertEquals(0.0, clip.durationSec, 0.0)
        assertEquals(0.0, clip.recordedTs, 0.0)
        assertEquals(0L, clip.sizeBytes)
        assertNull(clip.thumbUrl)
    }

    @Test fun unsafeMediaPathsAndMissingIdentityAreSkipped() {
        val result = ClipParsing.serverClips(
            base,
            """{"clips":[{"channel":"c","name":"a","media_url":"https://elsewhere/m"},{"channel":"c","name":"b","media_url":"//elsewhere/m"},{"name":"c","media_url":"/m"},{"channel":"c","media_url":"/m"}]}""",
        )
        assertTrue(result.clips.isEmpty())
    }

    @Test fun absoluteThumbnailIsIgnored() {
        val clip = ClipParsing.serverClips(base, """{"clips":[{"channel":"c","name":"a","media_url":"/m","thumb_url":"https://elsewhere/t"}]}""").clips.single()
        assertNull(clip.thumbUrl)
    }

    @Test fun backslashThumbnailToForeignHostIsIgnored() {
        val clip = ClipParsing.serverClips(base, """{"clips":[{"channel":"c","name":"a","media_url":"/m","thumb_url":"/\\elsewhere.example/t"}]}""").clips.single()
        assertNull(clip.thumbUrl)
    }
}
