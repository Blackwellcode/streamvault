package io.github.blackwellcode.streamvault.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.Vod
import io.github.blackwellcode.streamvault.search.SearchIndex

/** Recordings directory: keys, merging, streamer count, search, and status line. */
class VodDirectoryTest {

    private fun vod(
        channel: String,
        name: String,
        ts: Long = 100L,
        title: String = name,
        category: String = "",
    ) = Vod(channel, name, title, category, 60L, ts, null, "", "", "")

    private fun entry(
        channel: String,
        name: String,
        ts: Long = 100L,
        title: String = name,
        category: String = "",
    ) = SearchIndex.Entry(vod(channel, name, ts, title, category))

    private fun channel(name: String, displayName: String = name) =
        Channel(name, displayName, null, live = false, vodCount = 1, latestTs = 0L)

    @Test
    fun streamerKeyNormalizesCaseYoutubeSuffixAndUnderscores() {
        assertEquals("pixelharbor", streamerKey("PixelHarbor"))
        assertEquals("pixelharbor", streamerKey("PixelHarbor_YouTube"))
        assertEquals("anna", streamerKey("_anna__youtube"))
        assertEquals("_youtube", streamerKey("_YOUTUBE"))
        assertEquals("___", streamerKey("___"))
    }

    @Test
    fun allVodsMergesRecentWithoutDuplicatesAndSortsNewestFirst() {
        val indexed = listOf(
            entry("anna", "a1.mp4", ts = 10L, title = "Index title"),
            entry("bert", "b1.mp4", ts = 30L),
        )
        val recent = listOf(
            vod("anna", "a1.mp4", ts = 99L, title = "Newer copy"),
            vod("carl", "c1.mp4", ts = 20L),
            vod("carl", "c1.mp4", ts = 50L),
        )

        val result = allVods(indexed, recent)

        assertEquals(listOf("b1.mp4", "c1.mp4", "a1.mp4"), result.map { it.vod.name })
        assertEquals("Index title", result.first { it.vod.name == "a1.mp4" }.vod.title)
        assertEquals(20L, result.first { it.vod.name == "c1.mp4" }.vod.recordedTs)
    }

    @Test
    fun vodStreamersOrdersKnownBeforeUnknownAndPrefersTwitchDisplayName() {
        val vods = listOf(
            entry("anna", "a1.mp4"),
            entry("anna_youtube", "a2.mp4"),
            entry("bert_youtube", "b1.mp4"),
            entry("bert", "b2.mp4"),
            entry("zeta", "z1.mp4"),
            entry("alpha", "al1.mp4"),
            entry("omega", "o1.mp4"),
            entry("omega", "o2.mp4"),
        )
        val channels = listOf(
            channel("anna_youtube", "Anna YT"),
            channel("anna", "Anna"),
            channel("empty", "Without VOD"),
            channel("bert", "Bert"),
            channel("bert_youtube", "Bert YT"),
        )

        assertEquals(
            listOf(
                VodStreamer("anna", "Anna", 2),
                VodStreamer("bert", "Bert", 2),
                VodStreamer("omega", "omega", 2),
                VodStreamer("alpha", "alpha", 1),
                VodStreamer("zeta", "zeta", 1),
            ),
            vodStreamers(vods, channels),
        )
    }

    @Test
    fun searchVodsFiltersByStreamerKeyAndNormalizedWords() {
        val vods = listOf(
            entry("anna_youtube", "clip_1.mp4", title = "Ärger_im_Büro", category = "Just Chatting"),
            entry("anna", "clip_2.mp4", title = "Late evening", category = "Retro"),
            entry("bert", "clip_3.mp4", title = "Aerger im Buero", category = "Retro"),
        )

        assertEquals(listOf("clip_1.mp4", "clip_2.mp4", "clip_3.mp4"), searchVods(vods, null, "   ").map { it.name })
        assertEquals(listOf("clip_1.mp4", "clip_2.mp4"), searchVods(vods, "anna", "").map { it.name })
        assertEquals(listOf("clip_1.mp4"), searchVods(vods, "anna", "AERGER buero chatting").map { it.name })
        assertEquals(emptyList<Vod>(), searchVods(vods, "anna", "retro aerger"))
    }

    @Test
    fun directoryStatusFormatsCountAndState() {
        assertEquals("1 recording", directoryStatus(1, 1, filtered = false, indexing = false, partial = false))
        assertEquals("5 recordings", directoryStatus(5, 5, filtered = false, indexing = false, partial = false))
        assertEquals("2 of 5 recordings", directoryStatus(2, 5, filtered = true, indexing = false, partial = false))
        assertEquals(
            "3 recordings · loading…",
            directoryStatus(3, 3, filtered = false, indexing = true, partial = true),
        )
        assertEquals(
            "2 of 5 recordings · incomplete",
            directoryStatus(2, 5, filtered = true, indexing = false, partial = true),
        )
    }
}
