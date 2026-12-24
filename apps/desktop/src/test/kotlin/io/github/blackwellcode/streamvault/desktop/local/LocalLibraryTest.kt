package io.github.blackwellcode.streamvault.desktop.local

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LocalLibraryTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun scansVideosSkipsNoiseAndReadsMetadataAndChat() {
        val root = temp.newFolder()
        val vod = File(root, "Lunarlab_/VODS/lunarlab_tw_2026-12-03_22-30-49.mp4").apply { parentFile.mkdirs(); writeText("video") }
        File(root, "Lunarlab_/chat_logs/lunarlab_tw_2026-12-03_22-30-49.jsonl").apply { parentFile.mkdirs(); writeText("{}") }
        File(root, "Lunarlab_/VODS/skip.mp4.partial").writeText("")
        File(root, ".meta/metadata.json").apply { parentFile.mkdirs(); writeText("""{"x/lunarlab_tw_2026-12-03_22-30-49.mp4":{"title":"Custom","category":"Game","duration":42,"started_at":1796337049}}""") }
        val result = LocalLibrary(root).scan().single()
        assertEquals("Lunarlab_/VODS/lunarlab_tw_2026-12-03_22-30-49.mp4", result.relKey)
        assertEquals("Lunarlab", result.channel)
        assertEquals("VODs", result.category)
        assertEquals("Custom", result.title)
        assertEquals("Game", result.game)
        assertEquals(42.0, result.durationSec!!, 0.0)
        assertEquals(vod.length(), result.sizeBytes)
        assertNotNull(result.chatFile)
    }

    @Test fun recordingPartsOfOneStreamKeepTheirOwnStartTime() {
        val root = temp.newFolder()
        val names = listOf("pixelharbor_tw_2026-12-08_07-28-03.mp4", "pixelharbor_tw_2026-12-08_10-07-35.mp4", "old.mp4")
        names.forEach { File(root, "pixelharbor/vods/$it").apply { parentFile.mkdirs(); writeText("v") } }
        File(root, ".meta/metadata.json").apply { parentFile.mkdirs() }
            .writeText(names.joinToString(",", "{", "}") { """"pixelharbor/$it":{"started_at":"2026-12-08T06:27:50Z"}""" })
        val times = LocalLibrary(root).scan().associate {
            it.file.name to java.time.Instant.ofEpochMilli(it.recordedAtMs).atZone(java.time.ZoneId.systemDefault()).toLocalTime().toString()
        }
        assertEquals("07:28:03", times[names[0]])
        assertEquals("10:07:35", times[names[1]])
        assertEquals(java.time.Instant.parse("2026-12-08T06:27:50Z").atZone(java.time.ZoneId.systemDefault()).toLocalTime().toString(), times[names[2]])
    }

    @Test fun sortsAndCountsChannelsCaseInsensitively() {
        val root = temp.newFolder()
        listOf("A/VODS/a.mp4", "a/VODS/b.mp4", "B/VODS/c.mp4").forEachIndexed { index, rel -> File(root, "$rel").apply { parentFile.mkdirs(); writeText(""); setLastModified(1_000L + index * 1_000L) } }
        val library = LocalLibrary(root)
        val vods = library.scan()
        assertEquals(listOf("A", "B"), library.channels(vods))
        assertEquals(listOf("c.mp4", "b.mp4", "a.mp4"), vods.map { it.file.name })
    }
}
