package io.github.blackwellcode.streamvault.ui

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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.TwitchBrowserModel
import io.github.blackwellcode.streamvault.TwitchFavorites
import io.github.blackwellcode.streamvault.TwitchRecorder
import io.github.blackwellcode.streamvault.admin.ActionOutcome
import io.github.blackwellcode.streamvault.admin.AdminResult
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.TwitchApi
import io.github.blackwellcode.streamvault.data.TwitchCategory
import io.github.blackwellcode.streamvault.data.TwitchChannel
import io.github.blackwellcode.streamvault.data.TwitchError
import io.github.blackwellcode.streamvault.data.TwitchPage
import io.github.blackwellcode.streamvault.data.TwitchResult
import io.github.blackwellcode.streamvault.data.TwitchSearch
import io.github.blackwellcode.streamvault.data.TwitchStream
import io.github.blackwellcode.streamvault.platform.Prefs
import io.github.blackwellcode.streamvault.player.LivePhase
import io.github.blackwellcode.streamvault.player.LiveUiState

/** Favorite star in the open stream with a fake server; pictures go to STREAMVAULT_SHOTS (folder) if set. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class StreamFavoriteTest {
    private class FakeApi : TwitchApi {
        var pins: TwitchResult<List<TwitchChannel>> = TwitchResult.Ok(emptyList())
        var pinLoads = 0
        val pinCalls = mutableListOf<Pair<String, Boolean>>()

        override suspend fun twitchStreams(gameId: String?, language: String?, after: String?) =
            TwitchResult.Ok(TwitchPage(emptyList<TwitchStream>(), null))
        override suspend fun twitchCategories(query: String?, after: String?) =
            TwitchResult.Ok(TwitchPage(emptyList<TwitchCategory>(), null))
        override suspend fun twitchSearch(query: String) = TwitchResult.Ok(TwitchSearch(emptyList(), emptyList()))
        override suspend fun twitchPins() = pins.also { pinLoads++ }
        override suspend fun setTwitchPin(login: String, pinned: Boolean): TwitchResult<Unit> {
            pinCalls += login to pinned
            return TwitchResult.Ok(Unit)
        }
    }

    private val api = FakeApi()
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
    private val model = TwitchBrowserModel(api, scope)
    private val recorder = object : TwitchRecorder {
        val calls = mutableListOf<String>()
        override suspend fun sources() = AdminResult.Ok(emptyMap<String, Boolean>())
        override suspend fun add(login: String): AdminResult<ActionOutcome> {
            calls += "add $login"
            return AdminResult.Ok(ActionOutcome(true, null))
        }
        override suspend fun setRecord(login: String, on: Boolean): AdminResult<ActionOutcome> {
            calls += "record $login $on"
            return AdminResult.Ok(ActionOutcome(true, null))
        }
    }
    private val favorites = TwitchFavorites(model, api, recorder, scope, Prefs(null))
    private val channel = Channel("zulu", "Zulu", null, live = true, vodCount = 0, latestTs = 0L, twitchLogin = "zulu")
    private val holds = mutableListOf<Boolean>()
    private val tasks = SceneDispatcher()
    private var time = 0L

    @After fun cleanup() = scope.cancel()

    private fun header(block: ImageComposeScene.() -> Unit) = onSwingThread {
        val favorite = StreamFavorite(streamChannel(channel)!!, model, favorites)
        val scene = ImageComposeScene(900, 500, Density(1f), coroutineContext = tasks) {
            StreamVaultTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    LiveInfoBar(
                        name = "Zulu",
                        state = LiveUiState(key = "zulu", displayName = "Zulu", phase = LivePhase.Idle, title = "A running title", game = "World of Warcraft", viewers = 1234),
                        info = null, onBack = {}, fullscreen = false, onToggleFullscreen = {}, onClip = {}, clipBusy = false, channel = channel,
                        actions = { StreamFavoriteButton(favorite) { holds += it } },
                        notice = streamFavoriteNotice(favorite),
                    )
                }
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

    // Right side of the header: margin 4, fullscreen 48, clip 48, then the star (48). The choice opens to the left.
    private val starX = 900f - 4f - 48f - 48f - 24f
    private val starY = 6f + 24f

    /** Opens the choice at the star and clicks row [row] (0 = top). */
    private fun ImageComposeScene.pick(row: Int) {
        click(starX, starY)
        click(starX - 60f, starY + 24f + 8f + 48f * row + 24f)
    }

    @Test fun `the star makes the open stream a favorite`() = header {
        assertEquals("watchlist loaded without visiting the Twitch page", 1, api.pinLoads)
        click(starX, starY)
        assertEquals("header stays while the choice is open", true, holds.last())
        shot("stream_choice")
        click(100f, 400f) // Clicking next to it closes the choice.
        assertEquals(false, holds.last())
        assertEquals(emptyList<Pair<String, Boolean>>(), api.pinCalls)
        pick(0)
        assertEquals(listOf("zulu" to true), api.pinCalls)
        assertEquals(false, holds.last())
        shot("stream_favorite")
    }

    @Test fun `notifying also works from the stream`() = header {
        pick(1)
        assertEquals(listOf("zulu" to true), api.pinCalls)
        assertEquals(setOf("zulu"), favorites.state.value.notify)
    }

    @Test fun `recording asks first and reports in the header`() = header {
        pick(2)
        assertEquals(emptyList<String>(), recorder.calls)
        assertEquals("header stays while the question is open", true, holds.last())
        shot("stream_record")
        click(644f, 307f) // Record
        assertEquals(listOf("add zulu"), recorder.calls)
        assertEquals(false, holds.last())
        assertTrue(favorites.state.value.message!!.ok)
        shot("stream_recorded")
    }

    @Test fun `an existing favorite is removed instead of remembered twice`() {
        api.pins = TwitchResult.Ok(listOf(streamChannel(channel)!!))
        header {
            pick(2) // Notify, record, remove
            assertEquals(listOf("zulu" to false), api.pinCalls)
        }
    }

    @Test fun `without a loaded watchlist the star reloads it instead of toggling blindly`() {
        api.pins = TwitchResult.Failed(TwitchError.Network)
        header {
            pick(0)
            assertEquals(2, api.pinLoads)
            assertEquals(emptyList<Pair<String, Boolean>>(), api.pinCalls)
        }
    }

    @Test fun `only Twitch channels get the star`() {
        assertEquals("zulu", streamChannel(channel.copy(twitchLogin = "Zulu"))!!.login)
        assertEquals("team_", streamChannel(channel.copy(name = "team_", twitchLogin = null))!!.login)
        assertNull(streamChannel(channel.copy(name = "team1_youtube", twitchLogin = null)))
        assertNull(streamChannel(channel.copy(name = "with space", twitchLogin = null)))
    }
}
