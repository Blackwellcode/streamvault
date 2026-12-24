package io.github.blackwellcode.streamvault.desktop.search

import org.junit.Assert.*
import org.junit.Test
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.Vod

class SearchIndexTest {
    @Test
    fun normalizesAccentsSeparatorsAndGermanCharacters() {
        assertEquals("ae oe ue ss cafe", SearchIndex.normalize("Ä Ö Ü ß Café"))
        assertEquals("hello world", SearchIndex.normalize("hello_world"))
    }

    @Test
    fun matchingRequiresEveryToken() {
        assertTrue(SearchIndex.matches("Alpha beta stream", listOf("alpha", "stream")))
        assertFalse(SearchIndex.matches("Alpha beta stream", listOf("alpha", "missing")))
        assertFalse(SearchIndex.matches("Alpha", emptyList()))
    }

    @Test
    fun shortQueryReturnsEmptyResults() {
        val results = SearchIndex.search("é", listOf(channel("one", "One", true)), listOf(vod("a", "one", "One", "Other", "one", 1L)))
        assertTrue(results.channels.isEmpty())
        assertTrue(results.vods.isEmpty())
    }

    @Test
    fun channelsSortLiveFirst() {
        val results = SearchIndex.search(
            "alpha",
            listOf(channel("z", "Zulu Alpha", false), channel("a", "Alpha", true), channel("b", "Beta Alpha", true)),
            emptyList(),
        )
        assertEquals(listOf("Alpha", "Beta Alpha", "Zulu Alpha"), results.channels.map { it.displayName })
    }

    @Test
    fun titleMatchesComeBeforeCategoryMatchesAndResultsAreCapped() {
        val results = SearchIndex.search(
            "alpha",
            emptyList(),
            listOf(
                vod("category", "Other", "Other title", "Alpha category", "c", 30L),
                vod("title-old", "Alpha", "Alpha title", "Other", "c", 10L),
                vod("title-new", "Alpha", "Alpha title", "Other", "c", 20L),
            ),
            maxVods = 2,
        )
        assertEquals(listOf("title-new", "title-old"), results.vods.map { it.mediaUrl })
    }

    private fun channel(name: String, displayName: String, live: Boolean) = Channel(
        name = name,
        displayName = displayName,
        avatarUrl = null,
        live = live,
        vodCount = 0,
        latestTs = 0L,
    )

    private fun vod(id: String, name: String, title: String, category: String, channel: String, recordedTs: Long) = Vod(
        channel = channel,
        name = name,
        title = title,
        category = category,
        durationSec = 0L,
        recordedTs = recordedTs,
        sizeBytes = null,
        thumbUrl = "",
        mediaUrl = id,
        chatUrl = "",
    )
}
