package io.github.blackwellcode.streamvault.ui

import android.content.Context
import android.content.SharedPreferences

/**
 * Chat in landscape (outer and inner display): video always fullscreen, chat semi-transparent over it as in the
 * YouTube/Twitch apps, showable and hideable with a button.
 * In portrait, the chat is always below the video; the mode does not apply there.
 */
enum class ChatMode {
    /** Chat semi-transparent over the video at the right edge. */
    Overlay,

    /** Video fullscreen without chat. */
    Off,
}

/** Which display the mode is saved for (outer display landscape, inner display landscape). */
enum class ChatModeSlot(val key: String, val default: ChatMode) {
    LowLandscape("chat_mode_low", ChatMode.Overlay),
    Wide("chat_mode_wide", ChatMode.Overlay),
}

/**
 * Read the stored value; unknown or missing values give the case's default.
 * The former "side" mode (chat column) no longer exists and thus becomes "Overlay".
 */
fun chatModeOf(stored: String?, slot: ChatModeSlot): ChatMode =
    ChatMode.entries.firstOrNull { it.name == stored } ?: slot.default

/** Show/hide with a button: overlay becomes Off and vice versa. */
fun ChatMode.toggled(): ChatMode = if (this == ChatMode.Off) ChatMode.Overlay else ChatMode.Off

/** Remembers the chat mode per case across app restarts (interface setting only, no content). */
class ChatModeStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("player_ui", Context.MODE_PRIVATE)

    fun get(slot: ChatModeSlot): ChatMode = chatModeOf(prefs.getString(slot.key, null), slot)

    fun set(slot: ChatModeSlot, mode: ChatMode) {
        prefs.edit().putString(slot.key, mode.name).apply()
    }

    /**
     * Zoom level of the video in fullscreen: 0 = whole picture (black bars), 1 = area filled
     * (edges cropped). Default: whole picture, so nothing is missing on the almost square
     * inner screen. The former `video_fill` switch is deliberately ignored.
     */
    var videoZoom: Float
        get() = prefs.getFloat("video_zoom", 0f).coerceIn(0f, 1f)
        set(value) {
            prefs.edit().putFloat("video_zoom", value.coerceIn(0f, 1f)).apply()
        }

    /** Last zoom level > 0; the “Fill picture” button jumps back there. Default: filled. */
    var videoZoomLast: Float
        get() = prefs.getFloat("video_zoom_last", 1f).coerceIn(MIN_TOGGLE_ZOOM, 1f)
        set(value) {
            prefs.edit().putFloat("video_zoom_last", value.coerceIn(MIN_TOGGLE_ZOOM, 1f)).apply()
        }

    private companion object {
        /** Smallest zoom level that the toggle button restores; below that it seems dead. */
        const val MIN_TOGGLE_ZOOM = 0.05f
    }
}
