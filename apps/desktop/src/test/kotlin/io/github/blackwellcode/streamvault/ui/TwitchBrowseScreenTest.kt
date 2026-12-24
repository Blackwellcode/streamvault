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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.CoroutineScope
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
import io.github.blackwellcode.streamvault.TwitchTab
import io.github.blackwellcode.streamvault.admin.ActionOutcome
import io.github.blackwellcode.streamvault.admin.AdminResult
import io.github.blackwellcode.streamvault.data.TwitchApi
import io.github.blackwellcode.streamvault.data.TwitchCategory
import io.github.blackwellcode.streamvault.data.TwitchChannel
import io.github.blackwellcode.streamvault.data.TwitchError
import io.github.blackwellcode.streamvault.data.TwitchPage
import io.github.blackwellcode.streamvault.data.TwitchResult
import io.github.blackwellcode.streamvault.data.TwitchSearch
import io.github.blackwellcode.streamvault.data.TwitchStream
import io.github.blackwellcode.streamvault.platform.Prefs
import java.io.File

/** Twitch page with a fake server; pictures go to STREAMVAULT_SHOTS (folder) if set. */
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class TwitchBrowseScreenTest {
    // Port 9 refuses at once: the test needs no network.
    private val image = "http://127.0.0.1:9/{width}x{height}.jpg"

    private inner class FakeApi : TwitchApi {
        var fail: TwitchError? = null
        val pages = mutableListOf<String?>()
        val pinCalls = mutableListOf<Pair<String, Boolean>>()
        var pins = listOf(
            TwitchChannel("live_one", "Live_One", true, "A running title", "Just Chatting", 1234, null, image),
            TwitchChannel("off_one", "Off_One", false, "", "", null),
            TwitchChannel("off_two", "Off_Two", false, "", "", null, statusKnown = false),
        )

        private fun <T> answer(value: T): TwitchResult<T> = fail?.let { TwitchResult.Failed(it) } ?: TwitchResult.Ok(value)

        override suspend fun twitchStreams(gameId: String?, language: String?, after: String?): TwitchResult<TwitchPage<TwitchStream>> {
            pages += after
            val start = if (after == null) 0 else 24
            return answer(TwitchPage(List(24) { stream(start + it) }, if (after == null) "c1" else null))
        }

        override suspend fun twitchCategories(query: String?, after: String?) =
            answer(TwitchPage(List(20) { TwitchCategory("$it", "Category with a long name $it", image) }, null))

        override suspend fun twitchSearch(query: String) = answer(TwitchSearch(pins, listOf(TwitchCategory("7", "World of Warcraft", image))))
        override suspend fun twitchPins() = answer(pins)
        override suspend fun setTwitchPin(login: String, pinned: Boolean): TwitchResult<Unit> {
            pinCalls += login to pinned
            return answer(Unit)
        }
    }

    private fun stream(i: Int) = TwitchStream("demo_$i", "Demo_$i", "A fairly long stream title that wraps onto two lines and then ends, number $i", "World of Warcraft", 48_000 - i, image)

    private val api = FakeApi()
    private val tasks = SceneDispatcher()

    /** Like in the app the model runs on the thread that draws; after its search delay it would otherwise change the state from another one. */
    private val modelScope = CoroutineScope(Job() + tasks)
    private val model = TwitchBrowserModel(api, modelScope)
    private val recorder = object : TwitchRecorder {
        val calls = mutableListOf<String>()
        override suspend fun sources() = AdminResult.Ok(mapOf("demo_1" to true))
        override suspend fun add(login: String): AdminResult<ActionOutcome> {
            calls += "add $login"
            return AdminResult.Ok(ActionOutcome(true, null))
        }
        override suspend fun setRecord(login: String, on: Boolean): AdminResult<ActionOutcome> {
            calls += "record $login $on"
            return AdminResult.Ok(ActionOutcome(true, null))
        }
    }
    private val favorites = TwitchFavorites(model, api, recorder, modelScope, Prefs(null))
    private val opened = mutableListOf<String>()
    private var time = 0L

    @After fun cleanup() = modelScope.cancel()

    private fun page(width: Int = 800, height: Int = 600, block: ImageComposeScene.() -> Unit) = onSwingThread {
        val scene = ImageComposeScene(width, height, Density(1f), coroutineContext = tasks) {
            StreamVaultTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    TwitchBrowseScreen(model, favorites, onOpen = { opened += it.login })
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

    private fun ImageComposeScene.click(x: Float, y: Float, button: PointerButton = PointerButton.Primary) {
        val down = PointerButtons(isPrimaryPressed = button == PointerButton.Primary, isSecondaryPressed = button == PointerButton.Secondary)
        sendPointerEvent(PointerEventType.Move, Offset(x, y))
        sendPointerEvent(PointerEventType.Press, Offset(x, y), buttons = down, button = button)
        sendPointerEvent(PointerEventType.Release, Offset(x, y), button = button)
        settle()
    }

    private fun ImageComposeScene.press(key: Key) {
        sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown))
        sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp))
        settle()
    }

    @Test fun `clicking a card opens the channel`() = page {
        click(150f, 300f)
        assertEquals(listOf("demo_0"), opened)
    }

    // First card: left margin 20, two columns; star 26 px from the top right corner.
    private val starX = 20f + 372f - 26f
    private val starY get() = cardTop + 26f

    /** Opens the choice at the star of the first card and clicks row [row] (0 = top). */
    private fun ImageComposeScene.pick(row: Int) {
        click(starX, starY)
        click(starX + 60f, starY + 20f + 8f + 48f * row + 24f)
    }

    @Test fun `the star remembers without opening the channel`() = page {
        click(starX, starY)
        assertEquals("first the choice", emptyList<Pair<String, Boolean>>(), api.pinCalls)
        shot("favorite_choice")
        click(starX, starY) // Clicking next to it closes the choice.
        pick(0)
        assertEquals(listOf("demo_0" to true), api.pinCalls)
        assertEquals(emptySet<String>(), favorites.state.value.notify)
        assertEquals(emptyList<String>(), opened)
    }

    @Test fun `notifying remembers the channel and the wish`() = page {
        pick(1)
        assertEquals(listOf("demo_0" to true), api.pinCalls)
        assertEquals(setOf("demo_0"), favorites.state.value.notify)
        assertEquals(emptyList<String>(), opened)
        shot("favorite_notify")
        // Now it is a favorite: the top row stops the notifications.
        pick(0)
        assertEquals(emptySet<String>(), favorites.state.value.notify)
        assertTrue("stays a favorite", "demo_0" in model.state.value.pinned)
    }

    @Test fun `recording asks first`() = page {
        pick(2)
        assertEquals(emptyList<String>(), recorder.calls)
        assertEquals(emptyList<Pair<String, Boolean>>(), api.pinCalls)
        assertEquals(emptyList<String>(), opened)
        shot("favorite_record")
        click(521f, 357f) // Cancel
        assertEquals(emptyList<String>(), recorder.calls)
        pick(2)
        click(609f, 357f) // Record
        assertEquals(listOf("add demo_0"), recorder.calls)
        assertEquals(listOf("demo_0" to true), api.pinCalls)
        assertTrue("reported", favorites.state.value.message!!.ok)
        shot("favorite_recorded")
    }

    @Test fun `an offline channel cannot be opened`() {
        api.pins = api.pins.filterNot { it.live }
        model.selectTab(TwitchTab.Pinned)
        page {
            click(150f, cardTop + 30f)
            assertEquals(emptyList<String>(), opened)
        }
    }

    @Test fun `arrow keys and enter open a channel`() = page {
        repeat(8) { press(Key.DirectionDown) }
        press(Key.Enter)
        assertTrue("opened: $opened", opened.isNotEmpty())
    }

    @Test fun `keys also arrive after switching into a category`() = page {
        model.selectTab(TwitchTab.Categories); settle()
        // The selected tile disappears on opening.
        repeat(4) { press(Key.DirectionDown) }
        press(Key.Enter)
        assertTrue("category open", model.state.value.category != null)
        repeat(8) { press(Key.DirectionDown) }
        press(Key.Enter)
        assertTrue("opened: $opened, category: ${model.state.value.category}", opened.isNotEmpty())
    }

    @Test fun `the end loads more exactly once`() = page {
        assertEquals(listOf<String?>(null), api.pages)
        repeat(60) {
            sendPointerEvent(PointerEventType.Scroll, Offset(400f, 400f), scrollDelta = Offset(0f, 20f))
            settle()
        }
        assertEquals(listOf(null, "c1"), api.pages)
        assertEquals(48, model.state.value.streams.items.size)
    }

    @Test fun `open a category and go back`() {
        model.selectTab(TwitchTab.Categories)
        page {
            click(80f, cardTop + 60f)
            assertEquals("0", model.state.value.category?.id)
            click(150f, 300f)
            assertEquals(listOf("demo_0"), opened)
            model.back()
            settle()
            assertNull(model.state.value.category)
        }
    }

    @Test fun `duplicate channels and search hits do not crash`() {
        api.pins = api.pins + api.pins
        model.openSearch()
        model.setQuery("live")
        page {
            val deadline = System.nanoTime() + 5_000_000_000L
            while (model.state.value.search == null && System.nanoTime() < deadline) { Thread.sleep(20); settle() }
            assertEquals(3, model.state.value.search?.channels?.size)
        }
    }

    @Test fun `all views can be drawn in every width`() {
        for ((width, height) in listOf(900 to 600, 1000 to 700, 1920 to 1080)) {
            model.reset()
            page(width, height) {
                shot("live_$width")
                model.selectTab(TwitchTab.Categories); settle(); shot("categories_$width")
                model.selectTab(TwitchTab.Pinned); settle(); shot("favorites_$width")
                model.openCategory(TwitchCategory("7", "World of Warcraft", image)); settle(); shot("category_$width")
                model.back()
                model.openSearch(); settle(); shot("search_empty_$width")
                model.setQuery("live")
                val deadline = System.nanoTime() + 5_000_000_000L
                while (model.state.value.search == null && System.nanoTime() < deadline) { Thread.sleep(20); settle() }
                settle(); shot("search_$width")
                model.back(); settle()
                api.fail = TwitchError.NotConfigured
                model.setLanguage("de"); model.selectTab(TwitchTab.Live); settle(); shot("error_$width")
                api.fail = null
                assertEquals(TwitchError.NotConfigured, model.state.value.streams.error)
            }
        }
    }

    private val cardTop = 136f
}
