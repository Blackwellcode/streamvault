package io.github.blackwellcode.streamvault.desktop.player

import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.AfterClass
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import io.github.blackwellcode.streamvault.desktop.media.MediaProxy
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Smoke test stage 1: libVLC plays an MP4 (with seeking over HTTP Range) and an
 * HLS stream, both via MediaProxy. Without video (`--no-video`).
 * Skipped if libVLC or ffmpeg are missing.
 */
class VlcPlaybackSmokeTest {

    companion object {
        private lateinit var dir: File
        private lateinit var upstream: MockWebServer
        private lateinit var proxy: MediaProxy
        private var ready = false

        @BeforeClass
        @JvmStatic
        fun setUpClass() {
            if (!VlcSupport.discover()) return
            dir = File("build/tmp/vlc-smoke").apply { deleteRecursively(); mkdirs() }
            val mp4 = File(dir, "vod.mp4")
            if (!ffmpeg("-f", "lavfi", "-i", "testsrc=size=320x240:rate=25", "-f", "lavfi", "-i", "sine=frequency=440",
                    "-t", "20", "-c:v", "libx264", "-g", "25", "-pix_fmt", "yuv420p", "-c:a", "aac",
                    "-movflags", "+faststart", mp4.path)) return
            val hlsDir = File(dir, "hls").apply { mkdirs() }
            if (!ffmpeg("-f", "lavfi", "-i", "testsrc=size=320x240:rate=25", "-t", "12",
                    "-c:v", "libx264", "-g", "50", "-pix_fmt", "yuv420p",
                    "-f", "hls", "-hls_time", "2", "-hls_list_size", "0",
                    "-hls_segment_filename", File(hlsDir, "seg%03d.ts").path, File(hlsDir, "index.m3u8").path)) return

            upstream = MockWebServer()
            upstream.dispatcher = RangeFileDispatcher(dir)
            upstream.start()
            proxy = MediaProxy(OkHttpClient(), upstream.url("/")).start()
            ready = true
        }

        @AfterClass
        @JvmStatic
        fun tearDownClass() {
            if (::proxy.isInitialized) proxy.close()
            if (::upstream.isInitialized) upstream.close()
        }

        private fun ffmpeg(vararg args: String): Boolean = try {
            val p = ProcessBuilder(listOf("ffmpeg", "-y", "-loglevel", "error") + args)
                .redirectErrorStream(true).start()
            p.inputStream.readAllBytes()
            p.waitFor(120, TimeUnit.SECONDS) && p.exitValue() == 0
        } catch (e: java.io.IOException) {
            false
        }
    }

    private class RangeFileDispatcher(private val root: File) : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.url.encodedPath.removePrefix("/")
            val file = File(root, path)
            if (!file.isFile) return MockResponse.Builder().code(404).build()
            val bytes = file.readBytes()
            val type = when {
                path.endsWith(".m3u8") -> "application/vnd.apple.mpegurl"
                path.endsWith(".ts") -> "video/mp2t"
                else -> "video/mp4"
            }
            val range = request.headers["Range"]
            if (range != null && range.startsWith("bytes=")) {
                val (s, e) = range.removePrefix("bytes=").split("-", limit = 2)
                val start = s.toInt()
                val end = if (e.isBlank()) bytes.size - 1 else minOf(e.toInt(), bytes.size - 1)
                return MockResponse.Builder().code(206)
                    .addHeader("Content-Type", type)
                    .addHeader("Accept-Ranges", "bytes")
                    .addHeader("Content-Range", "bytes $start-$end/${bytes.size}")
                    .body(Buffer().write(bytes, start, end - start + 1))
                    .build()
            }
            return MockResponse.Builder().code(200)
                .addHeader("Content-Type", type)
                .addHeader("Accept-Ranges", "bytes")
                .body(Buffer().write(bytes))
                .build()
        }
    }

    private fun play(url: String, seekToMs: Long?, expectAtLeastMs: Long) {
        // Without video output: vdummy plus hardware decoder crashes natively when seeking
        // (see docs/DECISIONS.md). The real video path is tested by vodSeeksInWindow.
        val factory = MediaPlayerFactory("--no-video", "--aout=adummy", "--quiet")
        val player = factory.mediaPlayers().newMediaPlayer()
        try {
            val playing = CountDownLatch(1)
            val error = CountDownLatch(1)
            val maxTime = AtomicLong(-1)
            player.events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
                override fun playing(mediaPlayer: MediaPlayer) = playing.countDown()
                override fun error(mediaPlayer: MediaPlayer) = error.countDown()
                override fun timeChanged(mediaPlayer: MediaPlayer, newTime: Long) {
                    maxTime.accumulateAndGet(newTime, ::maxOf)
                }
            })
            assertTrue("play() started", player.media().play(url))
            assertTrue("Playback starts", playing.await(20, TimeUnit.SECONDS))
            if (seekToMs != null) player.controls().setTime(seekToMs)
            val deadline = System.currentTimeMillis() + 20_000
            while (maxTime.get() < expectAtLeastMs && System.currentTimeMillis() < deadline) {
                assertTrue("no error", error.count == 1L)
                Thread.sleep(100)
            }
            assertTrue("Time ${maxTime.get()} ms >= $expectAtLeastMs ms", maxTime.get() >= expectAtLeastMs)
        } finally {
            player.controls().stop()
            player.release()
            factory.release()
        }
    }

    @Test
    fun vodPlaysAndSeeksThroughProxy() {
        assumeTrue("libVLC/ffmpeg missing", ready)
        play(proxy.proxyUrl("/vod.mp4"), seekToMs = 15_000, expectAtLeastMs = 15_000)
    }

    @Test
    fun hlsPlaysThroughProxy() {
        assumeTrue("libVLC/ffmpeg missing", ready)
        play(proxy.proxyUrl("/hls/index.m3u8"), seekToMs = null, expectAtLeastMs = 2_000)
    }

    /**
     * Real video output in a window (like in the app). Briefly opens a window,
     * so only runs with the environment variable STREAMVAULT_VLC_WINDOW=1.
     */
    @Test
    fun vodSeeksInWindow() {
        assumeTrue("libVLC/ffmpeg missing", ready)
        assumeTrue("STREAMVAULT_VLC_WINDOW=1 not set", System.getenv("STREAMVAULT_VLC_WINDOW") == "1")
        assumeTrue("no display", !java.awt.GraphicsEnvironment.isHeadless())
        lateinit var frame: javax.swing.JFrame
        lateinit var component: uk.co.caprica.vlcj.player.component.EmbeddedMediaPlayerComponent
        javax.swing.SwingUtilities.invokeAndWait {
            component = uk.co.caprica.vlcj.player.component.EmbeddedMediaPlayerComponent()
            frame = javax.swing.JFrame("vlc-smoke").apply {
                contentPane = component
                setSize(480, 360)
                isVisible = true
            }
        }
        try {
            val player = component.mediaPlayer()
            player.audio().isMute = true
            val playing = CountDownLatch(1)
            val maxTime = AtomicLong(-1)
            player.events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
                override fun playing(mediaPlayer: MediaPlayer) = playing.countDown()
                override fun timeChanged(mediaPlayer: MediaPlayer, newTime: Long) {
                    maxTime.accumulateAndGet(newTime, ::maxOf)
                }
            })
            assertTrue("play() started", player.media().play(proxy.proxyUrl("/vod.mp4")))
            assertTrue("Playback starts", playing.await(20, TimeUnit.SECONDS))
            Thread.sleep(500)
            player.controls().setTime(15_000)
            val deadline = System.currentTimeMillis() + 15_000
            while (maxTime.get() < 16_000 && System.currentTimeMillis() < deadline) Thread.sleep(100)
            assertTrue("Time ${maxTime.get()} ms >= 16000 ms", maxTime.get() >= 16_000)
        } finally {
            component.mediaPlayer().controls().stop()
            javax.swing.SwingUtilities.invokeAndWait {
                component.release()
                frame.dispose()
            }
        }
    }
}
