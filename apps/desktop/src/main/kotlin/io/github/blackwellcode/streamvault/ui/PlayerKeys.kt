package io.github.blackwellcode.streamvault.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type

/** Keyboard commands in the player (desktop replacement for the swipe gestures of the Android app). */
enum class PlayerCommand {
    TogglePause,
    SeekBack,
    SeekForward,

    /** Shift + arrow: one minute. */
    SeekBackLong,
    SeekForwardLong,
    VolumeUp,
    VolumeDown,
    ToggleMute,
    ToggleFullscreen,

    /** Esc: exit fullscreen first, otherwise close the player. */
    Back,
    ToggleChat,
    Next,
    Previous,
    SpeedUp,
    SpeedDown,

    /** I: mini-player (small window, always on top) on/off. */
    ToggleMini,
}

/** May keep running while the key is held (seeking, volume up/down, faster/slower). */
val PlayerCommand.repeats: Boolean
    get() = when (this) {
        PlayerCommand.SeekBack, PlayerCommand.SeekForward,
        PlayerCommand.SeekBackLong, PlayerCommand.SeekForwardLong,
        PlayerCommand.VolumeUp, PlayerCommand.VolumeDown,
        PlayerCommand.SpeedUp, PlayerCommand.SpeedDown -> true
        else -> false
    }

/**
 * Detects Windows key repeat: the same key goes down again without having been released.
 * If the release is lost (focus change), it expires after [REPEAT_GAP_MS].
 */
class HeldKeys(private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private val lastDown = HashMap<Key, Long>()

    fun isRepeat(event: KeyEvent): Boolean = when (event.type) {
        KeyEventType.KeyDown -> down(event.key)
        KeyEventType.KeyUp -> { up(event.key); false }
        else -> false
    }

    internal fun down(key: Key): Boolean {
        val now = nowMs()
        val before = lastDown.put(key, now)
        return before != null && now - before < REPEAT_GAP_MS
    }

    internal fun up(key: Key) {
        lastDown.remove(key)
    }

    private companion object {
        /** Windows waits 250 ms to 1 s before the first repeat, depending on the setting. */
        const val REPEAT_GAP_MS = 1_200L
    }
}

/** Seek step for Shift + arrow. */
const val LONG_SEEK_MS = 60_000L

/** Volume step of the arrow keys (libVLC scale 0–200). */
const val VOLUME_STEP = 10

/**
 * Maps a key to a command; null = the key does not belong to the player (e.g. typing in the search field).
 * Mapping follows common video players: Space/K, arrows, J/L, M, F, C, I, Shift+N/P, Shift+. and Shift+,.
 */
fun playerCommandOf(key: Key, shift: Boolean = false, ctrl: Boolean = false, alt: Boolean = false): PlayerCommand? {
    if (ctrl || alt) return null
    return when (key) {
        Key.Spacebar, Key.K, Key.MediaPlayPause -> PlayerCommand.TogglePause
        Key.DirectionLeft -> if (shift) PlayerCommand.SeekBackLong else PlayerCommand.SeekBack
        Key.DirectionRight -> if (shift) PlayerCommand.SeekForwardLong else PlayerCommand.SeekForward
        Key.J -> PlayerCommand.SeekBack
        Key.L -> PlayerCommand.SeekForward
        Key.DirectionUp -> PlayerCommand.VolumeUp
        Key.DirectionDown -> PlayerCommand.VolumeDown
        Key.M -> PlayerCommand.ToggleMute
        Key.F, Key.F11 -> PlayerCommand.ToggleFullscreen
        Key.Escape -> PlayerCommand.Back
        Key.C -> PlayerCommand.ToggleChat
        Key.I -> PlayerCommand.ToggleMini
        Key.N -> if (shift) PlayerCommand.Next else null
        Key.P -> if (shift) PlayerCommand.Previous else null
        Key.MediaNext -> PlayerCommand.Next
        Key.MediaPrevious -> PlayerCommand.Previous
        Key.Period -> if (shift) PlayerCommand.SpeedUp else null
        Key.Comma -> if (shift) PlayerCommand.SpeedDown else null
        else -> null
    }
}

/**
 * Digits 0–9 (main row and numpad) seek to 0–90 % of the duration, as on YouTube.
 * Returns the percentage or null if the key is not a digit or Shift/Ctrl/Alt is pressed.
 */
fun seekPercentOf(key: Key, shift: Boolean = false, ctrl: Boolean = false, alt: Boolean = false): Int? {
    if (shift || ctrl || alt) return null
    val digit = when (key) {
        Key.Zero, Key.NumPad0 -> 0
        Key.One, Key.NumPad1 -> 1
        Key.Two, Key.NumPad2 -> 2
        Key.Three, Key.NumPad3 -> 3
        Key.Four, Key.NumPad4 -> 4
        Key.Five, Key.NumPad5 -> 5
        Key.Six, Key.NumPad6 -> 6
        Key.Seven, Key.NumPad7 -> 7
        Key.Eight, Key.NumPad8 -> 8
        Key.Nine, Key.NumPad9 -> 9
        else -> return null
    }
    return digit * 10
}

/** Target position for [percent] percent of [durationMs]; null without a known duration. */
fun percentPositionMs(durationMs: Long, percent: Int): Long? =
    if (durationMs <= 0) null else durationMs * percent.coerceIn(0, 100) / 100

/** Time display `m:ss` or `h:mm:ss`; negative values count as 0. */
fun formatPlayerTime(ms: Long): String {
    val total = (ms.coerceAtLeast(0) / 1000)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
