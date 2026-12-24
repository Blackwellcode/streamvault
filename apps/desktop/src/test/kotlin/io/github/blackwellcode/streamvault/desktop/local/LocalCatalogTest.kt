package io.github.blackwellcode.streamvault.desktop.local

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withTimeout
import io.github.blackwellcode.streamvault.ui.filterVods
import io.github.blackwellcode.streamvault.ui.mergeVods
import io.github.blackwellcode.streamvault.ui.streamerKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LocalCatalogTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun local(
        relKey: String = "Pixelharbor/VODS/x.mp4",
        channel: String = "Pixelharbor",
        title: String = "Evening stream",
        game: String = "Puzzle Game",
        category: String = "VODs",
        duration: Double? = null,
        file: File = File("C:\\Videos\\Pixelharbor\\VODS\\x.mp4"),
    ) = LocalVod(
        relKey = relKey, channel = channel, category = category, file = file, title = title, game = game,
        recordedAtMs = 1_796_504_637_000L, durationSec = duration, sizeBytes = 123_456L, chatFile = null,
    )

    @Test
    fun thumbKeyHashesPathSizeAndWholeSeconds() {
        // Expected value from coreutils: sha1("Pixelharbor/VODS/x.mp4|123456|1796504637")
        assertEquals(
            "9eb3d699779133a9b05ffe0a4742537df73962a4",
            LocalThumbGenerator.thumbKey("Pixelharbor/VODS/x.mp4", 123_456L, 1_796_504_637_999L),
        )
    }

    @Test
    fun localVodBecomesPlayableVod() {
        val vod = localToVod(local(), thumb = null, durationSec = 3600.4)
        assertEquals("Pixelharbor", vod.channel)
        assertEquals("Pixelharbor/VODS/x.mp4", vod.name)
        assertEquals("Puzzle Game", vod.category)
        assertEquals(3600L, vod.durationSec)
        assertEquals(1_796_504_637L, vod.recordedTs)
        assertTrue(vod.mediaUrl, vod.mediaUrl.startsWith("file:///"))
        assertEquals("", vod.thumbUrl)
    }

    @Test
    fun ownDurationWinsAndCategoryIsFallback() {
        val vod = localToVod(local(game = "", duration = 100.0), thumb = null, durationSec = 3600.0)
        assertEquals(100L, vod.durationSec)
        assertEquals("VODs", vod.category)
    }

    @Test
    fun filterByChannelAndText() {
        val a = LocalEntry(local(channel = "Pixelharbor", title = "Evening stream"), localToVod(local(), null, null))
        val bLocal = local(relKey = "Studio/vods/y.mp4", channel = "Studio", title = "Studiocast", game = "Just Chatting")
        val b = LocalEntry(bLocal, localToVod(bLocal, null, null))
        fun filter(channel: String?, query: String) =
            filterVods(mergeVods(emptyList(), listOf(a, b)), channel?.let(::streamerKey), query).map { it.local }
        assertEquals(listOf(a, b), filter(null, ""))
        assertEquals(listOf(b), filter("studio", ""))
        assertEquals(listOf(b), filter(null, "chatting"))
        assertEquals(emptyList<LocalEntry>(), filter("Pixelharbor", "chatting"))
        assertEquals(listOf(a, b), filter(null, "  "))
    }

    @Test
    fun scanErrorEndsInFailedStateInsteadOfEndlessLoading() = runBlocking {
        val catalog = LocalCatalog(CoroutineScope(Dispatchers.Default), findRoot = { throw SecurityException("denied") })
        catalog.reload()
        val state = withTimeout(5_000) { catalog.state.first { it !is LocalCatalogState.Loading } }
        assertEquals(LocalCatalogState.Failed("No access"), state)
    }

    @Test
    fun scansLibraryWithThumbsFromCacheFolder() = runBlocking {
        val root = tmp.newFolder("drive")
        val video = File(root, "SampleChannel/vods/samplechannel_tw_2026-01-02_03-04-05.mp4").apply { parentFile.mkdirs(); writeText("x") }
        val thumbs = tmp.newFolder("cache", "thumbs")
        val key = LocalThumbGenerator.thumbKey("SampleChannel/vods/${video.name}", video.length(), video.lastModified())
        File(thumbs, "$key.jpg").writeText("jpg")
        val catalog = LocalCatalog(
            CoroutineScope(Dispatchers.Default),
            findRoot = { root },
            thumbSource = LocalThumbGenerator(thumbs, null, null),
        )
        catalog.reload()
        val state = withTimeout(5_000) { catalog.state.first { it !is LocalCatalogState.Loading } } as LocalCatalogState.Ready
        assertEquals(1, state.entries.size)
        assertTrue(state.entries.single().vod.thumbUrl.endsWith("$key.jpg"))
    }
}
