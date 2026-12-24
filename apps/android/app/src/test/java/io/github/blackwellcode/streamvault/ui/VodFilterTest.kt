package io.github.blackwellcode.streamvault.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import io.github.blackwellcode.streamvault.data.Vod

class VodFilterTest {

    private fun vod(
        name: String,
        title: String,
        category: String = "Just Chatting",
    ) = Vod(
        channel = "testchannel",
        name = name,
        title = title,
        category = category,
        durationSec = 3_600L,
        recordedTs = 1_700_000_000L,
        sizeBytes = null,
        thumbUrl = "https://example.invalid/$name.jpg",
        mediaUrl = "https://example.invalid/$name.mp4",
        chatUrl = "https://example.invalid/$name.chat",
    )

    @Test
    fun emptyQueryAndAllStatusReturnsSameInstance() {
        val list = listOf(vod("v1", "Evening stream"), vod("v2", "Late round"))

        assertSame(list, filterVods(list, "", VodStatus.All, progressOf = { null }, watchedOf = { false }))
        assertSame(list, filterVods(list, "   ", VodStatus.All, progressOf = { null }, watchedOf = { false }))
    }

    @Test
    fun caseInsensitiveMatch() {
        val v1 = vod("v1", "Elden Ring Café Arena", "Elden Ring")
        val v2 = vod("v2", "Cosy talk", "Just Chatting")
        val list = listOf(v1, v2)

        assertEquals(
            listOf(v1),
            filterVods(list, "eLdEn", VodStatus.All, progressOf = { null }, watchedOf = { false }),
        )
        assertEquals(
            listOf(v1),
            filterVods(list, "CAFÉ", VodStatus.All, progressOf = { null }, watchedOf = { false }),
        )
    }

    @Test
    fun multipleWordsAllRequiredInAnyOrder() {
        val v1 = vod("v1", "Façade boss fight in the evening", "Elden Ring")
        val v2 = vod("v2", "Façade shopping in the morning", "IRL")
        val list = listOf(v1, v2)

        assertEquals(
            listOf(v1),
            filterVods(list, "  evening   façade ", VodStatus.All, progressOf = { null }, watchedOf = { false }),
        )
        assertEquals(
            emptyList<Vod>(),
            filterVods(list, "façade minecraft", VodStatus.All, progressOf = { null }, watchedOf = { false }),
        )
    }

    @Test
    fun matchesCategoryAndAcrossTitleAndCategory() {
        val v1 = vod("v1", "Relaxed Sunday", "Puzzle Game")
        val v2 = vod("v2", "Relaxed Monday", "Racing Game")
        val list = listOf(v1, v2)

        assertEquals(
            listOf(v1),
            filterVods(list, "puzzle", VodStatus.All, progressOf = { null }, watchedOf = { false }),
        )
        assertEquals(
            listOf(v2),
            filterVods(list, "relaxed racing", VodStatus.All, progressOf = { null }, watchedOf = { false }),
        )
    }

    @Test
    fun filtersEachStatusCorrectly() {
        val unwatched = vod("v1", "Unwatched")
        val inProgress = vod("v2", "In progress")
        val watchedWithoutPosition = vod("v3", "Watched 1")
        val watchedWithPosition = vod("v4", "Watched 2")
        val list = listOf(unwatched, inProgress, watchedWithoutPosition, watchedWithPosition)

        val progress = mapOf("v2" to 0.35f, "v4" to 0.9f)
        val watched = setOf("v3", "v4")
        val progressOf: (Vod) -> Float? = { progress[it.name] }
        val watchedOf: (Vod) -> Boolean = { it.name in watched }

        assertEquals(list, filterVods(list, "", VodStatus.All, progressOf, watchedOf))
        assertEquals(listOf(unwatched), filterVods(list, "", VodStatus.Unwatched, progressOf, watchedOf))
        assertEquals(listOf(inProgress), filterVods(list, "", VodStatus.InProgress, progressOf, watchedOf))
        assertEquals(
            listOf(watchedWithoutPosition, watchedWithPosition),
            filterVods(list, "", VodStatus.Watched, progressOf, watchedOf),
        )
    }

    @Test
    fun combinesQueryAndStatus() {
        val v1 = vod("v1", "Raid evening", "Puzzle Game")
        val v2 = vod("v2", "Raid night", "Puzzle Game")
        val v3 = vod("v3", "Talk evening", "Just Chatting")
        val list = listOf(v1, v2, v3)

        val progressOf: (Vod) -> Float? = { if (it.name != "v1") 0.5f else null }
        val watchedOf: (Vod) -> Boolean = { false }

        assertEquals(
            listOf(v2),
            filterVods(list, "puzzle", VodStatus.InProgress, progressOf, watchedOf),
        )
    }

    @Test
    fun duplicateVodNamesRemainDuplicatedAndKeepOrder() {
        val first = vod("2026-12-01-stream", "Part 1 raid", "Puzzle Game")
        val other = vod("2026-12-02-stream", "Pause", "Just Chatting")
        val duplicate = vod("2026-12-01-stream", "Part 2 raid", "Puzzle Game")
        val list = listOf(first, other, duplicate)

        val result = filterVods(
            list,
            "raid",
            VodStatus.Unwatched,
            progressOf = { null },
            watchedOf = { false },
        )

        assertEquals(listOf(first, duplicate), result)
    }
}
