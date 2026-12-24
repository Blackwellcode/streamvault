package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import io.github.blackwellcode.streamvault.LibraryUiState
import io.github.blackwellcode.streamvault.VodListState
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.Vod
import io.github.blackwellcode.streamvault.desktop.local.LocalCatalogState
import io.github.blackwellcode.streamvault.desktop.local.LocalEntry
import io.github.blackwellcode.streamvault.desktop.local.LocalVod
import io.github.blackwellcode.streamvault.desktop.local.localToVod
import java.io.File
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** VODs page with server and drive recordings; images go to STREAMVAULT_SHOTS (folder) if set. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class AllVodsTest {
    private fun server(channel: String, file: String, ts: Long, title: String = file) =
        Vod(channel, file, title, "World of Warcraft", 3_600, ts, null, "", "", "")

    private fun disk(channel: String, file: String, ts: Long, title: String = file): LocalEntry {
        val local = LocalVod("$channel/$file", channel, "VODs", File("X:/archive/$channel/$file"), title, "Diablo IV", ts * 1000, 7_200.0, 1, null)
        return LocalEntry(local, localToVod(local, null, null))
    }

    private fun channel(name: String, display: String, live: Boolean = false) =
        Channel(name, display, null, live = live, vodCount = 3, latestTs = 0)

    private fun ready(vararg entries: LocalEntry) = LocalCatalogState.Ready(File("X:/archive"), entries.toList(), emptyList())
    private fun List<VodItem>.files() = map { it.vod.name.substringAfterLast('/') }

    @Test fun `server and drive are mixed, newest first`() {
        val items = mergeVods(
            listOf(server("demo_", "a.mp4", 100), server("other", "b.mp4", 300)),
            listOf(disk("demo", "c.mp4", 200), disk("demo", "d.mp4", 400)),
        )
        assertEquals(listOf("d.mp4", "b.mp4", "c.mp4", "a.mp4"), items.files())
        assertEquals(listOf(false, true, false, true), items.map { it.onServer })
    }

    @Test fun `the same recording appears once and remembers its copy on the drive`() {
        val copy = disk("demo", "A.mp4", 100)
        val items = mergeVods(listOf(server("demo_", "a.mp4", 100), server("demo_", "a.mp4", 100)), listOf(copy))
        assertEquals(copy, items.single().local)
        assertTrue(items.single().onServer)
    }

    @Test fun `the same file name in another channel stays reachable`() {
        val items = mergeVods(listOf(server("demo", "x.mp4", 1)), listOf(disk("other", "x.mp4", 2)))
        assertEquals(listOf(false, true), items.map { it.onServer })
        assertNull(items.last().local)
    }

    @Test fun `keys are unique`() {
        val items = mergeVods(
            listOf(server("a", "x.mp4", 1), server("b", "x.mp4", 2)),
            listOf(disk("a", "vods/y.mp4", 3), disk("a", "old/y.mp4", 4)),
        )
        assertEquals(4, items.map { it.key }.distinct().size)
    }

    @Test fun `a streamer gets one filter despite different spellings`() {
        val items = mergeVods(
            listOf(server("demo_", "a.mp4", 1), server("Demo__youtube", "b.mp4", 2)),
            listOf(disk("demo", "c.mp4", 3), disk("old_channel", "d.mp4", 4)),
        )
        val streamers = vodStreamers(items, listOf(channel("other", "Other"), channel("demo_", "Demo"), channel("demo__youtube", "Demo YT")))
        assertEquals(listOf(VodStreamer("demo", "Demo", 3), VodStreamer("old_channel", "old_channel", 1)), streamers)
        assertEquals(listOf("c.mp4", "b.mp4", "a.mp4"), filterVods(items, "demo", "").files())
    }

    @Test fun `search text filters, punctuation alone finds nothing`() {
        val items = mergeVods(listOf(server("a", "a.mp4", 1, "Raid night"), server("a", "b.mp4", 2, "Talking")), emptyList())
        assertEquals(listOf("a.mp4"), filterVods(items, null, "raid").files())
        assertEquals(2, filterVods(items, null, "  ").size)
        assertEquals(0, filterVods(items, null, "--").size)
    }

    @Test fun `a copy on the drive is also found by folder and game`() {
        val items = mergeVods(listOf(server("demo", "a.mp4", 1), server("demo", "b.mp4", 2)), listOf(disk("demo", "season/a.mp4", 1)))
        assertEquals(listOf("a.mp4"), filterVods(items, null, "season").files())
        assertEquals(listOf("a.mp4"), filterVods(items, null, "diablo").files())
    }

    @Test fun `status line`() {
        assertEquals("${formatVodCount(12)}, 5 on the drive", vodsStatus(12, 5))
        assertEquals(formatVodCount(1), vodsStatus(1, 0))
    }

    // ---- page -------------------------------------------------------------------------------

    private val tasks = SceneDispatcher()
    private var time = 0L

    private fun scene(width: Int, height: Int, content: @Composable () -> Unit, block: ImageComposeScene.() -> Unit) = onSwingThread {
        val scene = ImageComposeScene(width, height, Density(1f), coroutineContext = tasks) {
            StreamVaultTheme { Box(Modifier.fillMaxSize().background(Vault.Background)) { content() } }
        }
        try {
            scene.settle()
            scene.block()
        } finally {
            scene.close()
        }
    }

    private fun ImageComposeScene.settle() = repeat(30) {
        tasks.runPending()
        render(time)
        time += 16_000_000L
    }

    private fun ImageComposeScene.click(x: Float, y: Float) {
        sendPointerEvent(PointerEventType.Move, Offset(x, y))
        sendPointerEvent(PointerEventType.Press, Offset(x, y), buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
        sendPointerEvent(PointerEventType.Release, Offset(x, y), button = PointerButton.Primary)
        settle()
    }

    private fun ImageComposeScene.shot(name: String) {
        val dir = System.getenv("STREAMVAULT_SHOTS")?.let(::File) ?: return
        dir.mkdirs()
        File(dir, "$name.png").writeBytes(render(time).encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    private fun ImageComposeScene.nodes(): List<SemanticsNode> {
        fun walk(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::walk)
        return semanticsOwners.flatMap { walk(it.rootSemanticsNode) }
    }

    private fun SemanticsNode.says(text: String) =
        config.getOrNull(SemanticsProperties.Text).orEmpty().any { text in it.text }

    private fun ImageComposeScene.shows(text: String) = nodes().any { it.says(text) }

    /** Clicks the smallest clickable element that carries [text]. */
    private fun ImageComposeScene.clickOn(text: String) {
        val node = nodes().filter { it.says(text) && it.config.getOrNull(SemanticsActions.OnClick) != null }
            .minBy { it.size.width * it.size.height }
        val center = node.boundsInRoot.center
        click(center.x, center.y)
    }

    @Composable
    private fun Page(
        server: List<Vod> = emptyList(),
        disk: LocalCatalogState = ready(),
        query: String = "",
        channelHits: List<Channel> = emptyList(),
        onOpenChannel: (Channel) -> Unit = {},
        onPlay: (Vod, List<Vod>) -> Unit = { _, _ -> },
        onOpenLocal: (LocalEntry) -> Unit = {},
        onChooseFolder: () -> Unit = {},
        channels: List<Channel> = emptyList(),
        partial: Boolean = false,
        error: String? = null,
        focusSearch: Boolean = false,
        onSearchFocused: () -> Unit = {},
        progressOf: (Vod) -> Float? = { null },
        localProgressOf: (LocalEntry) -> Float? = { 0.4f },
    ) = AllVodsScreen(
        server = server, channels = channels, disk = disk, diskRefreshing = false, indexing = false, indexedVods = server.size,
        partial = partial, error = error, query = query, onQuery = {}, channelHits = channelHits, onOpenChannel = onOpenChannel,
        progressOf = progressOf, localProgressOf = localProgressOf, onPlay = onPlay, onOpenLocal = onOpenLocal,
        onChooseFolder = onChooseFolder, onRefresh = {}, focusSearch = focusSearch, onSearchFocused = onSearchFocused,
    )

    @Test fun `the page plays from the server and from the drive`() {
        val channels = listOf(channel("other", "Other", live = true), channel("demo_", "Demo"))
        val serverVods = listOf(
            server("other", "o1.mp4", 1_781_000_000, "Dungeon evening"),
            server("demo_", "d1.mp4", 1_780_000_000, "Raid with the guild"),
            server("other", "o2.mp4", 1_779_000_000, "Relaxed leveling"),
        )
        val onlyDisk = disk("demo", "old.mp4", 1_779_500_000, "Old recording")
        val state = ready(onlyDisk, disk("other", "o2.mp4", 1_779_000_000))
        var played: Pair<Vod, List<Vod>>? = null
        var opened: LocalEntry? = null
        scene(1280, 800, {
            LibraryScreen(
                library = LibraryUiState(recent = VodListState(serverVods, page = 1), channels = channels),
                onLogout = {}, onRefresh = {}, onLoadMoreRecent = {}, onOpenChannel = {}, onCloseChannel = {}, onLoadMoreChannelVods = {},
                onReloadChannel = {}, onOpenLive = {}, onPlayVod = {}, onThemeChange = {},
                vodsContent = {
                    Page(serverVods, state, channels = channels, onPlay = { vod, list -> played = vod to list }, onOpenLocal = { opened = it })
                },
                clipsContent = {}, settingsContent = { _ -> },
                requestedTab = LibraryTab.Vods,
            )
        }) {
            shot("vods_page")
            assertTrue(shows("${formatVodCount(4)}, 2 on the drive"))
            clickOn("Dungeon evening")
            assertEquals("o1.mp4", played?.first?.name)
            assertEquals("previous and next follow the visible list", listOf("o1.mp4", "d1.mp4", "o2.mp4"), played?.second?.map { it.name })
            assertNull(opened)
            clickOn("Old recording")
            assertEquals(onlyDisk, opened)
        }
    }

    @Test fun `a click resumes the copy whose position the card shows`() {
        val vods = listOf(server("demo", "half.mp4", 3, "Watched from the drive"), server("demo", "both.mp4", 2, "Watched on both"), server("demo", "new.mp4", 1, "Not watched"))
        val copies = vods.map { disk("demo", it.name, it.recordedTs) }
        val played = mutableListOf<String>()
        val opened = mutableListOf<LocalEntry>()
        scene(1280, 800, {
            Page(
                vods, ready(*copies.toTypedArray()),
                progressOf = { if (it.name == "both.mp4") 0.2f else null },
                localProgressOf = { if (it.local.file.name == "new.mp4") null else 0.5f },
                onPlay = { vod, _ -> played += vod.name }, onOpenLocal = { opened += it },
            )
        }) {
            clickOn("Watched from the drive")
            assertEquals("only the copy has a position", listOf(copies[0]), opened)
            assertEquals(emptyList<String>(), played)
            clickOn("Watched on both")
            clickOn("Not watched")
            assertEquals("the server recording comes first otherwise", listOf("both.mp4", "new.mp4"), played)
            assertEquals(1, opened.size)
        }
    }

    @Test fun `the streamer filter narrows the list`() {
        val vods = listOf(server("demo", "a.mp4", 2, "First title"), server("other", "b.mp4", 1, "Second title"))
        scene(900, 700, { Page(vods, channels = listOf(channel("demo", "Demo"), channel("other", "Other"))) }) {
            clickOn("Other · 1")
            assertFalse(shows("First title"))
            assertTrue(shows("Second title"))
            clickOn("All")
            assertTrue(shows("First title"))
        }
    }

    @Test fun `channels matching the search open their page`() {
        val opened = mutableListOf<String>()
        scene(900, 700, { Page(query = "demo", channelHits = listOf(channel("demo", "Demo")), onOpenChannel = { opened += it.name }) }) {
            shot("vods_channel_hit")
            clickOn("Demo")
            assertEquals(listOf("demo"), opened)
        }
    }

    @Test fun `the folder can be chosen, changed and replaced after an error`() {
        var chosen = 0
        var state by mutableStateOf<LocalCatalogState>(LocalCatalogState.NoLibrary)
        scene(900, 700, { Page(disk = state, onChooseFolder = { chosen++ }) }) {
            shot("vods_no_folder")
            clickOn("Choose folder")
            assertEquals(1, chosen)
            state = ready(disk("demo", "a.mp4", 1))
            settle()
            assertTrue(shows(File("X:/archive").path))
            clickOn("Change folder")
            assertEquals(2, chosen)
            state = LocalCatalogState.Failed("not ready")
            settle()
            assertTrue(shows("could not be read (not ready)"))
            clickOn("Change folder")
            assertEquals(3, chosen)
        }
    }

    @Test fun `an incomplete list and errors are named`() {
        scene(900, 700, { Page(listOf(server("demo", "a.mp4", 1)), partial = true, error = "Channels could not be loaded.") }) {
            assertTrue(shows("not complete for all channels"))
            assertTrue(shows("Channels could not be loaded."))
        }
    }

    @Test fun `Ctrl+F jumps to the search field from a scrolled list`() {
        val vods = (1..80).map { server("demo", "v$it.mp4", it.toLong()) }
        var wanted by mutableStateOf(false)
        scene(900, 500, { Page(vods, focusSearch = wanted, onSearchFocused = { wanted = false }) }) {
            repeat(10) { sendPointerEvent(PointerEventType.Scroll, Offset(400f, 300f), scrollDelta = Offset(0f, 20f)) }
            settle()
            assertFalse("the head has scrolled away", shows("Change folder"))
            wanted = true
            settle()
            assertFalse(wanted)
            val focused = nodes().single { it.config.getOrNull(SemanticsProperties.Focused) == true }
            assertTrue("the text field has the focus", focused.config.contains(SemanticsActions.SetText))
        }
    }
}
