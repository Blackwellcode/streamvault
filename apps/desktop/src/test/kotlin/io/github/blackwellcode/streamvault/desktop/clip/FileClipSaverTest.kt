package io.github.blackwellcode.streamvault.desktop.clip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import io.github.blackwellcode.streamvault.data.ClipJob
import io.github.blackwellcode.streamvault.data.ClipStatus
import java.io.File
import java.io.IOException

class FileClipSaverTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun savesClipInsideChannelDirectory() {
        val root = temporaryFolder.newFolder("clips")
        val result = save(root, job(streamer = "Channel"), "clip bytes")

        assertEquals(root.resolve("Channel/clip.mp4").absolutePath, result)
        assertEquals("clip bytes", root.resolve("Channel/clip.mp4").readText())
    }

    @Test
    fun sameNameGetsNumberedSuffix() {
        val root = temporaryFolder.newFolder("clips")
        save(root, job(), "first")
        val result = save(root, job(), "second")

        assertEquals(root.resolve("streamer/clip (2).mp4").absolutePath, result)
        assertEquals("first", root.resolve("streamer/clip.mp4").readText())
    }

    @Test
    fun pathAttacksStayUnderRoot() {
        val root = temporaryFolder.newFolder("clips")
        val inputs = listOf("../x", "C:\\y", "a/b")
        for (input in inputs) {
            val result = save(root, job(streamer = input, filename = input), "safe")
            assertTrue(File(result).canonicalPath.startsWith(root.canonicalPath + File.separator))
            assertTrue(java.io.File(result).isFile)
        }
    }

    @Test
    fun windowsDeviceNamesGetPrefixed() {
        val root = temporaryFolder.newFolder("clips")
        val result = save(root, job(streamer = "CON", filename = "nul.mp4"), "safe")

        assertEquals(root.resolve("_CON/_nul.mp4").absolutePath, result)
        assertEquals("safe", File(result).readText())
    }

    @Test
    fun longChannelNameIsShortened() {
        val root = temporaryFolder.newFolder("clips")
        val result = save(root, job(streamer = "k".repeat(300)), "safe")

        assertEquals(120, File(result).parentFile.name.length)
    }

    @Test
    fun failedWriteRemovesPartFileAndRethrows() {
        val root = temporaryFolder.newFolder("clips")
        val failure = IOException("write failed")
        var thrown = false
        try {
            kotlinx.coroutines.runBlocking {
                FileClipSaver(root) { 1L }.save(job()) { throw failure }
            }
        } catch (caught: IOException) {
            thrown = true
            assertEquals(failure, caught)
        }

        if (!thrown) fail("write exception was swallowed")
        assertTrue(root.resolve("streamer").isDirectory)
        assertTrue(root.resolve("streamer").listFiles { _, name -> name.endsWith(".part") }!!.isEmpty())
        assertFalse(root.resolve("streamer/clip.mp4").exists())
    }

    private fun save(root: java.io.File, job: ClipJob, content: String): String =
        kotlinx.coroutines.runBlocking {
            FileClipSaver(root) { 1L }.save(job) { it.write(content.toByteArray()) }
        }

    private fun job(streamer: String = "streamer", filename: String = "clip.mp4") =
        ClipJob("id", ClipStatus.DONE, "", streamer, filename, "/media", 1.0)
}
