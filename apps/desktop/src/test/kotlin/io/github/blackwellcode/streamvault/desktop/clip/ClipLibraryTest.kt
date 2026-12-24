package io.github.blackwellcode.streamvault.desktop.clip

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ClipLibraryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun listsMp4FilesSortedAndIgnoresOtherEntries() {
        val root = temporaryFolder.newFolder("clips")
        val channel = File(root, "Alpha").apply { mkdir() }
        val newer = File(channel, "z-new.MP4").apply { writeText("new") }
        val older = File(channel, "a-old.mp4").apply { writeText("old") }
        File(channel, "partial.mp4.part").writeText("part")
        File(channel, ".hidden.mp4").writeText("hidden")
        File(root, "root.mp4").writeText("root")
        newer.setLastModified(2000L)
        older.setLastModified(1000L)

        assertEquals(listOf("z-new.MP4", "a-old.mp4"), ClipLibrary(root).list().map { it.file.name })
    }

    @Test
    fun ignoresEmptyMp4Files() {
        val root = temporaryFolder.newFolder("clips")
        val channel = File(root, "Alpha").apply { mkdir() }
        File(channel, "reserved.mp4").createNewFile()
        File(channel, "full.mp4").writeText("clip")

        assertEquals(listOf("full.mp4"), ClipLibrary(root).list().map { it.file.name })
    }

    @Test
    fun missingRootReturnsEmptyList() {
        assertTrue(ClipLibrary(File(temporaryFolder.root, "missing")).list().isEmpty())
    }

    @Test
    fun containsUsesCanonicalPath() {
        val root = temporaryFolder.newFolder("clips")
        val actual = File(root, "real.mp4").apply { writeText("clip") }
        assertTrue(ClipLibrary(root).contains(actual))
        assertFalse(ClipLibrary(root).contains(File(root, "../outside.mp4")))
    }

    @Test
    fun channelsAreUniqueAndCaseInsensitivelySorted() {
        val library = ClipLibrary(temporaryFolder.root)
        val clips = listOf(
            LocalClip("zulu", File("z.mp4"), 0L, 0L),
            LocalClip("Alpha", File("a.mp4"), 0L, 0L),
            LocalClip("zulu", File("z2.mp4"), 0L, 0L),
            LocalClip("beta", File("b.mp4"), 0L, 0L),
        )

        assertEquals(listOf("Alpha", "beta", "zulu"), library.channels(clips))
    }
}
