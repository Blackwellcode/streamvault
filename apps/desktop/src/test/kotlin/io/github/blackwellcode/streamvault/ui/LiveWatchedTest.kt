package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.LiveWatchHistory
import io.github.blackwellcode.streamvault.data.Vod
import io.github.blackwellcode.streamvault.desktop.live.StreamInfo
import io.github.blackwellcode.streamvault.player.LiveUiState
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant

/** Display of the time watched live on cards, timeline and headers. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class LiveWatchedTest {
    private val history = LiveWatchHistory.parse(
        """{"ok":true,"channels":[{"channel":"demo_channel","watched_sec":7980}],"items":[
        {"channel":"demo_channel","filename":"a.mp4","duration_sec":1000,"watched_sec":2520,"ranges":[[200,400],[700,800]]}]}""",
    )
    private val vod = Vod("demo_channel", "a.mp4", "Evening stream", "Just Chatting", 14_400, 1_766_500_000, null, "", "", "")

    private fun draw(width: Int, height: Int, name: String, watched: LiveWatchHistory = history, content: @Composable () -> Unit): Bitmap {
        lateinit var result: Bitmap
        onSwingThread {
            val tasks = SceneDispatcher()
            val scene = ImageComposeScene(width, height, Density(1f), coroutineContext = tasks) {
                StreamVaultTheme {
                    CompositionLocalProvider(LocalLiveWatch provides watched) {
                        Box(Modifier.fillMaxSize().background(Vault.Background)) { content() }
                    }
                }
            }
            try {
                var image: Image? = null
                repeat(20) {
                    tasks.runPending()
                    image = scene.render(it * 16_000_000L)
                }
                System.getenv("STREAMVAULT_SHOTS")?.let(::File)?.let { dir ->
                    dir.mkdirs()
                    File(dir, "$name.png").writeBytes(image!!.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                }
                result = Bitmap.makeFromImage(image!!)
            } finally {
                scene.close()
            }
        }
        return result
    }

    /** The yellow of the live marks; progress and track have other colors. */
    private fun Bitmap.markedAt(x: Int, y: Int): Boolean {
        val c = getColor(x, y)
        return (c shr 16 and 255) > 200 && (c shr 8 and 255) > 150 && (c and 255) < 130
    }

    private fun Bitmap.pixels() = buildList { for (y in 0 until height) for (x in 0 until width) add(getColor(x, y)) }

    @Test fun `time is given in hours and minutes`() {
        assertEquals("under 1 min", formatWatched(59))
        assertEquals("1 min", formatWatched(60))
        assertEquals("42 min", formatWatched(2_520))
        assertEquals("1 h", formatWatched(3_600))
        assertEquals("Watched live: 2 h 13 min", watchedLiveLabel(7_980))
    }

    @Test fun `short parts stay visible and inside the track`() {
        assertEquals(20f to 20f, markSpan(0.2f..0.4f, 100f, 2f))
        assertEquals(98f to 2f, markSpan(0.999f..1f, 100f, 2f))
    }

    @Test fun `the card shows the watched parts at the edge of the image`() {
        val image = draw(320, 260, "live_card") { Box(Modifier.width(320.dp)) { VodCard(vod, 0.5f, {}) } }
        // Image 320 x 180: marks right above the progress, 20-40 % and 70-80 %.
        assertTrue(image.markedAt(96, 174))
        assertTrue(image.markedAt(240, 174))
        assertFalse(image.markedAt(30, 174))
        assertFalse(image.markedAt(180, 174))
    }

    @Test fun `the timeline marks the parts below the track`() {
        val ranges = history.recording("demo_channel", "a.mp4")!!.ranges
        val image = draw(832, 26, "live_timeline") { PlayerTimeline(0.1f, true, null, ranges, {}, {}) }
        // Track from 16 to 816, center at y = 15.
        assertTrue(image.markedAt(256, 21))
        assertTrue(image.markedAt(616, 21))
        assertFalse(image.markedAt(100, 21))
        assertFalse(image.markedAt(456, 21))
    }

    @Test fun `both player headers show the time watched live`() {
        val channel = Channel("demo_channel", "Demo", null, live = true, vodCount = 3, latestTs = 0L)
        // Without a start time nothing ticks, so both images differ only by the watched time.
        val info = StreamInfo("Evening stream", "Just Chatting", 1234, null as Instant?, live = true, recording = true)
        val live = @Composable { LiveInfoBar("demo_channel", LiveUiState(), info, {}, false, {}, {}, false, channel) }
        assertNotEquals(draw(900, 140, "live_header") { live() }.pixels(), draw(900, 140, "live_header_none", LiveWatchHistory()) { live() }.pixels())
        fun recorded(sec: Long) = draw(900, 140, "vod_header_$sec") {
            Column { PlayerHeader(channel, vod.title, vod.category, false, {}, false, {}, { RecordedStats(vod.recordedTs, sec) }) }
        }.pixels()
        assertNotEquals(recorded(2_520), recorded(0))
    }
}
