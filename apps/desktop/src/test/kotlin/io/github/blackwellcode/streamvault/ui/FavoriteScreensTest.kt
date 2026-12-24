package io.github.blackwellcode.streamvault.ui

import io.github.blackwellcode.streamvault.admin.SourceRow
import io.github.blackwellcode.streamvault.admin.ArchiveRow
import io.github.blackwellcode.streamvault.admin.AdminViewModel
import io.github.blackwellcode.streamvault.admin.AdminClient
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.jetbrains.skia.EncodedImageFormat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.TwitchBrowserModel
import io.github.blackwellcode.streamvault.TwitchFavorites
import io.github.blackwellcode.streamvault.TwitchRecorder
import io.github.blackwellcode.streamvault.desktop.live.LiveAlertPrefs
import io.github.blackwellcode.streamvault.admin.ActionOutcome
import io.github.blackwellcode.streamvault.admin.AdminResult
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.TwitchApi
import io.github.blackwellcode.streamvault.data.TwitchCategory
import io.github.blackwellcode.streamvault.data.TwitchChannel
import io.github.blackwellcode.streamvault.data.TwitchPage
import io.github.blackwellcode.streamvault.data.TwitchResult
import io.github.blackwellcode.streamvault.data.TwitchSearch
import io.github.blackwellcode.streamvault.data.TwitchStream
import io.github.blackwellcode.streamvault.favoriteLiveChannels
import io.github.blackwellcode.streamvault.favoriteStreamers
import androidx.compose.ui.unit.dp
import io.github.blackwellcode.streamvault.platform.Prefs

/** Channels in the settings, favorites on the Live page and under "My streamers"; pictures go to STREAMVAULT_SHOTS (folder) if set. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class FavoriteScreensTest {
    private class FakeApi : TwitchApi {
        var pins: List<TwitchChannel> = emptyList()
        var pinLoads = 0
        val pinCalls = mutableListOf<Pair<String, Boolean>>()

        override suspend fun twitchStreams(gameId: String?, language: String?, after: String?) =
            TwitchResult.Ok(TwitchPage(emptyList<TwitchStream>(), null))
        override suspend fun twitchCategories(query: String?, after: String?) =
            TwitchResult.Ok(TwitchPage(emptyList<TwitchCategory>(), null))
        override suspend fun twitchSearch(query: String) = TwitchResult.Ok(TwitchSearch(emptyList(), emptyList()))
        override suspend fun twitchPins(): TwitchResult<List<TwitchChannel>> {
            pinLoads++
            return TwitchResult.Ok(pins)
        }
        override suspend fun setTwitchPin(login: String, pinned: Boolean): TwitchResult<Unit> {
            pinCalls += login to pinned
            return TwitchResult.Ok(Unit)
        }
    }

    private val api = FakeApi().apply {
        pins = listOf(
            TwitchChannel("bravo", "Bravo", live = false, title = "", gameName = "", viewers = 0, avatarUrl = null, thumbnailUrl = null, statusKnown = true),
            TwitchChannel("zulu", "Zulu", live = true, title = "Raid night", gameName = "World of Warcraft", viewers = 812, avatarUrl = null, thumbnailUrl = null, statusKnown = true),
            TwitchChannel("alpha", "Alpha", live = false, title = "", gameName = "", viewers = 0, avatarUrl = null, thumbnailUrl = null, statusKnown = true),
        )
    }
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
    private val model = TwitchBrowserModel(api, scope)
    private val serverCalls = mutableListOf<String>()
    private val recorder = object : TwitchRecorder {
        override suspend fun sources() = AdminResult.Ok(mapOf("zulu" to true, "own" to false))
        override suspend fun add(login: String) = AdminResult.Ok(ActionOutcome(true, null)).also { serverCalls += "add $login" }
        override suspend fun setRecord(login: String, on: Boolean) =
            AdminResult.Ok(ActionOutcome(true, null)).also { serverCalls += "record $login $on" }
    }
    private val alertPrefs = LiveAlertPrefs(Prefs(null))
    private val favorites = TwitchFavorites(model, api, recorder, scope, Prefs(null))
    private val tasks = SceneDispatcher()
    private var time = 0L

    @After fun cleanup() = scope.cancel()

    private fun scene(width: Int, height: Int, content: @androidx.compose.runtime.Composable () -> Unit, block: ImageComposeScene.() -> Unit) = onSwingThread {
        val scene = ImageComposeScene(width, height, Density(1f), coroutineContext = tasks) {
            StreamVaultTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { content() }
            }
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

    private fun ImageComposeScene.shot(name: String) {
        val dir = System.getenv("STREAMVAULT_SHOTS")?.let(::File) ?: return
        dir.mkdirs()
        File(dir, "$name.png").writeBytes(render(time).encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    private fun ImageComposeScene.click(x: Float, y: Float) {
        sendPointerEvent(PointerEventType.Move, Offset(x, y))
        sendPointerEvent(PointerEventType.Press, Offset(x, y), buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
        sendPointerEvent(PointerEventType.Release, Offset(x, y), button = PointerButton.Primary)
        settle()
    }

    @Test fun `settings show every channel once with notification and recording`() {
        val own = listOf(Channel("own", "Own", null, live = false, vodCount = 3, latestTs = 0L, twitchLogin = "own"))
        scene(1200, 640, { ChannelSettingsList(own, FavoriteControls(model, favorites), alertPrefs, admin = true) }) {
            assertEquals("list reloaded on opening", 1, api.pinLoads)
            assertEquals(setOf("zulu"), favorites.state.value.recorded)
            shot("settings_channels")
            // Rows: Zulu (live), Alpha, Bravo, Own. Switch positions taken from the picture.
            click(WINDOWS_X, rowY(0))
            assertEquals("Zulu is no archive channel: favorite notification", setOf("zulu"), favorites.state.value.notify)
            click(WINDOWS_X, rowY(3))
            assertEquals("Own is an archive channel: mute list", setOf("own"), alertPrefs.state.value.muted)
            shot("settings_channels_switched")
            click(RECORD_X, rowY(3))
            assertEquals("recording asks first", 0, serverCalls.size)
            shot("settings_channels_record")
        }
    }

    @Test fun `the star filter and notifications for the shown channels`() {
        val own = listOf(Channel("own", "Own", null, live = false, vodCount = 3, latestTs = 0L, twitchLogin = "own"))
        scene(1200, 640, { ChannelSettingsList(own, FavoriteControls(model, favorites), alertPrefs, admin = true) }) {
            click(CHIP_STAR_X, CHIP_Y)
            shot("settings_channels_star")
            // Shown: Alpha and Bravo; "On" toggles only their notification, not Zulu or the archive channel Own.
            click(BULK_ON_X, CHIP_Y)
            assertEquals(setOf("alpha", "bravo"), favorites.state.value.notify)
            assertEquals(emptySet<String>(), alertPrefs.state.value.muted)
            click(CHIP_ALL_X, CHIP_Y)
            click(BULK_ON_X, CHIP_Y)
            assertEquals(setOf("alpha", "bravo", "zulu"), favorites.state.value.notify)
            assertTrue(serverCalls.isEmpty())
        }
        // Narrow window: nothing may be cut off or overlap (visual check).
        scene(760, 640, { ChannelSettingsList(own, FavoriteControls(model, favorites), alertPrefs, admin = true) }) {
            shot("settings_channels_narrow")
        }
    }

    @Test fun `switching an own channel on does not report its ended star wish to the account`() {
        val own = listOf(Channel("own", "Own", null, live = false, vodCount = 3, latestTs = 0L, twitchLogin = "own"))
        alertPrefs.applyMuted("own", true)
        favorites.applyNotify("own", true)
        val reported = mutableListOf<Pair<String, Boolean>>()
        favorites.onNotify = { login, on -> reported += login to on }
        alertPrefs.onMuted = { name, muted -> reported += name to !muted }
        scene(1200, 640, { ChannelSettingsList(own, FavoriteControls(model, favorites), alertPrefs, admin = true) }) {
            click(BULK_ON_X, CHIP_Y)
            assertEquals(emptySet<String>(), alertPrefs.state.value.muted)
            assertFalse("own" in favorites.state.value.notify)
            assertEquals("only the switch itself, not the ended wish", listOf("own" to true), reported.filter { it.first == "own" })
        }
    }

    @Test fun `the admin area unfolds the server tools per archive channel`() {
        val own = listOf(Channel("own", "Own", null, live = false, vodCount = 3, latestTs = 0L, twitchLogin = "own"))
        fun src(name: String, platform: String, record: Boolean) = SourceRow(name, platform, record, live = false, recording = false, sourceUrl = "")
        val archives = listOf(
            ArchiveRow("own", sources = listOf(src("own", "twitch", false), src("own_youtube", "youtube", true))),
            ArchiveRow("old_channel", sources = listOf(src("old_channel", "kick", true))),
        )
        // No server answer needed: it only unfolds, nothing is toggled.
        val vm = AdminViewModel(AdminClient({ "http://127.0.0.1:9/".toHttpUrl() }, OkHttpClient()), onLoggedOut = {})
        scene(1200, 1000, {
            ChannelSettingsList(own, FavoriteControls(model, favorites), alertPrefs, admin = true,
                tools = adminChannelTools(archives, idle = true, vm = vm, ask = {}))
        }) {
            shot("admin_channels")
            click(MANAGE_X, rowY(3) + ADMIN_TOP)
            shot("admin_channels_manage")
        }
        assertTrue(serverCalls.isEmpty())
    }

    @Test fun `Live shows only favorites that went live next to the own channels`() {
        val own = listOf(
            Channel("own", "Own", null, live = true, vodCount = 3, latestTs = 0L, twitchLogin = "own", twitchLive = true, viewers = 40),
            Channel("alpha", "Alpha", null, live = false, vodCount = 9, latestTs = 0L, twitchLogin = "alpha"),
        )
        val opened = mutableListOf<String>()
        model.reloadPins()
        val merged = own.filter { it.live } + favoriteLiveChannels(own, model.state.value.pins.items)
        assertEquals(listOf("own", "zulu"), merged.map { it.name })
        scene(1200, 700, { LiveTab(merged, refreshing = false, error = null, onOpen = { opened += it.name }, onRefresh = {}) }) {
            shot("live_with_favorite")
        }
    }

    @Test fun `My streamers shows own channels and all favorites with marks`() {
        val own = listOf(
            Channel("own", "Own", null, live = false, vodCount = 3, latestTs = 0L, twitchLogin = "own"),
            Channel("alpha", "Alpha", null, live = false, vodCount = 9, latestTs = 0L, twitchLogin = "alpha"),
        )
        model.reloadPins()
        favorites.refresh()
        favorites.setNotify(model.state.value.pins.items.first { it.login == "bravo" }, true)
        val streamers = favoriteStreamers(own, model.state.value.pins.items).sortedByDescending { it.live }
        // Zulu live (foreign), then own channels, then Bravo as a foreign favorite; Alpha not twice.
        assertEquals(listOf("zulu", "own", "alpha", "bravo"), streamers.map { it.name })
        assertTrue(streamers.first { it.name == "bravo" }.foreign)
        val opened = mutableListOf<String>()
        scene(900, 260, {
            StreamerRail(streamers, onOpenChannel = { opened += "page ${it.name}" }, onOpenLive = { opened += "live ${it.name}" },
                padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp), favorites = FavoriteControls(model, favorites))
        }) {
            shot("my_streamers")
            // Bubbles are 80 wide with a gap of 14: Bravo is the fourth.
            click(20f + 3 * 94f + 40f, 50f)
            assertEquals("a foreign favorite without a stream opens no channel page", emptyList<String>(), opened)
            shot("my_streamers_choice")
            click(850f, 240f) // Clicking next to it closes the choice.
            click(20f + 40f, 50f)
            assertEquals(listOf("live zulu"), opened)
        }
    }

    private companion object {
        // From settings_channels.png (1200 wide): switch centers and row distance.
        const val WINDOWS_X = 996f
        const val RECORD_X = 1100f
        fun rowY(row: Int) = 273f + row * 58f
        const val CHIP_Y = 179f
        const val CHIP_ALL_X = 34f
        const val CHIP_STAR_X = 422f
        const val BULK_ON_X = 1086f
        const val MANAGE_X = 1172f
        const val ADMIN_TOP = 54f
    }
}
