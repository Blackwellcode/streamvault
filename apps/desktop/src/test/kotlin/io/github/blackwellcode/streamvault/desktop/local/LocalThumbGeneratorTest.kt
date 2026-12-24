package io.github.blackwellcode.streamvault.desktop.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LocalThumbGeneratorTest {
    @get:Rule val temp = TemporaryFolder()

    private fun vod(file: File = File(temp.root, "video.mp4")): LocalVod = LocalVod(
        relKey = "SampleChannel/vods/video.mp4", channel = "Channel", category = "VODs", file = file,
        title = "Video", game = "", recordedAtMs = 1L, durationSec = null, sizeBytes = 17L, chatFile = null,
    )

    @Test fun seekUsesTenPercentAndFiveSecondMinimumOrSixtySecondFallback() {
        assertEquals(5, LocalThumbGenerator.seekSecond(20.0))
        assertEquals(12, LocalThumbGenerator.seekSecond(120.0))
        assertEquals(60, LocalThumbGenerator.seekSecond(null))
    }

    @Test fun findsFfmpegInInjectedPath() {
        val bin = temp.newFolder("bin")
        val executable = File(bin, "ffmpeg.exe").apply { writeText("stub") }
        val generator = LocalThumbGenerator(temp.newFolder("thumbs"), bin.path, null)
        assertEquals(executable, generator.findFfmpeg())
    }

    @Test fun failedKeysAreReadAndWritten() {
        val thumbs = temp.newFolder("thumbs")
        val video = File(temp.root, "video.mp4").apply { writeText("x") }
        val item = vod(video)
        val key = LocalThumbGenerator.thumbKey(item.relKey, item.sizeBytes, item.file.lastModified())
        File(thumbs, "failed.txt").writeText("$key\n")
        val skipped = LocalThumbGenerator(thumbs, null, null)
        assertNull(skipped.generate(item))
        val bin = temp.newFolder("broken-bin")
        File(bin, "ffmpeg.exe").writeText("not an executable")
        val writable = LocalThumbGenerator(temp.newFolder("new-thumbs"), bin.path, null)
        assertNull(writable.generate(item))
        assertTrue(File(writable.image(item)?.parentFile ?: File(temp.root, "new-thumbs"), "failed.txt").isFile)
        assertTrue(File(temp.root, "new-thumbs/failed.txt").readText().contains(key))
    }

    @Test fun unreachableFileIsNotRememberedAsBroken() {
        val bin = temp.newFolder("bin")
        File(bin, "ffmpeg.exe").writeText("not an executable")
        val thumbs = temp.newFolder("thumbs")
        assertNull(LocalThumbGenerator(thumbs, bin.path, null).generate(vod(File(temp.root, "unplugged.mp4"))))
        assertTrue(!File(thumbs, "failed.txt").exists())
    }
}
