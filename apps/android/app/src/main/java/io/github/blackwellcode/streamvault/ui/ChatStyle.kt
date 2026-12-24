package io.github.blackwellcode.streamvault.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Chat font size (overlay and chat below the video, VOD and live). */
enum class ChatFontSize(val label: String, val scale: Float) {
    Small("Small", 0.85f),
    Medium("Medium", 1.0f),
    Large("Large", 1.2f),
}

/** Opacity of the dark frame behind the overlay chat. */
enum class ChatBackground(val label: String, val alpha: Float) {
    Off("Off", 0f),
    Light("Light", 0.38f),
    Strong("Strong", 0.62f),
}

/** Width of the overlay chat: share of the area, limited to [min]–[max]. */
enum class ChatWidth(val label: String, val fraction: Float, val min: Dp, val max: Dp) {
    Narrow("Narrow", 0.28f, 200.dp, 300.dp),
    Medium("Medium", 0.36f, 240.dp, 380.dp),
    Wide("Wide", 0.46f, 280.dp, 520.dp),
}

/** Chat appearance; the default matches how it was before the settings existed. */
data class ChatStyle(
    val font: ChatFontSize = ChatFontSize.Medium,
    val background: ChatBackground = ChatBackground.Light,
    val width: ChatWidth = ChatWidth.Medium,
)

/** Read the stored name; unknown or missing values give the default. */
fun chatFontSizeOf(stored: String?): ChatFontSize =
    ChatFontSize.entries.firstOrNull { it.name == stored } ?: ChatFontSize.Medium

fun chatBackgroundOf(stored: String?): ChatBackground =
    ChatBackground.entries.firstOrNull { it.name == stored } ?: ChatBackground.Light

fun chatWidthOf(stored: String?): ChatWidth =
    ChatWidth.entries.firstOrNull { it.name == stored } ?: ChatWidth.Medium

/** Remembers the chat appearance across app restarts (interface setting only, no content). */
class ChatStyleStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("player_ui", Context.MODE_PRIVATE)

    fun get(): ChatStyle = ChatStyle(
        font = chatFontSizeOf(prefs.getString(KEY_FONT, null)),
        background = chatBackgroundOf(prefs.getString(KEY_BG, null)),
        width = chatWidthOf(prefs.getString(KEY_WIDTH, null)),
    )

    fun set(style: ChatStyle) {
        prefs.edit()
            .putString(KEY_FONT, style.font.name)
            .putString(KEY_BG, style.background.name)
            .putString(KEY_WIDTH, style.width.name)
            .apply()
    }

    private companion object {
        const val KEY_FONT = "chat_font"
        const val KEY_BG = "chat_bg"
        const val KEY_WIDTH = "chat_width"
    }
}

/** Chat appearance state in the player; [update] applies immediately and is saved. */
class ChatStyleHolder internal constructor(private val store: ChatStyleStore) {
    var style: ChatStyle by mutableStateOf(store.get())
        private set

    fun update(next: ChatStyle) {
        style = next
        store.set(next)
    }
}

@Composable
internal fun rememberChatStyle(): ChatStyleHolder {
    val context = LocalContext.current
    return remember(context) { ChatStyleHolder(ChatStyleStore(context)) }
}

/** Chat appearance for ChatPane, live chat and OverlayChatFrame. */
val LocalChatStyle = staticCompositionLocalOf { ChatStyle() }
