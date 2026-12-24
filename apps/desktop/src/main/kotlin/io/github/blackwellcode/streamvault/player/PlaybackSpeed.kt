package io.github.blackwellcode.streamvault.player

import io.github.blackwellcode.streamvault.data.Vod
import io.github.blackwellcode.streamvault.platform.Prefs

/** Supported playback speeds of the VOD player. */
enum class PlaybackSpeed(val factor: Float, val label: String) {
    Speed0_5(0.5f, "0.5×"),
    Speed0_75(0.75f, "0.75×"),
    Normal(1.0f, "1.0×"),
    Speed1_25(1.25f, "1.25×"),
    Speed1_5(1.5f, "1.5×"),
    Speed1_75(1.75f, "1.75×"),
    Speed2_0(2.0f, "2.0×");

    companion object {
        /** Maps a factor to a valid level; unknown or invalid values give [Normal] (1.0). */
        fun fromFactor(value: Float?): PlaybackSpeed {
            if (value == null || !value.isFinite()) return Normal
            return entries.firstOrNull { it.factor == value } ?: Normal
        }
    }
}

/** Player settings (file `player_ui.properties`): speed and autoplay next. */
class PlayerPrefs(private val prefs: Prefs = Prefs.named(PREFS_NAME)) {

    fun speed(): PlaybackSpeed = PlaybackSpeed.fromFactor(prefs.getString(KEY_PLAYBACK_SPEED, null)?.toFloatOrNull())

    fun setSpeed(speed: PlaybackSpeed) = prefs.edit().putString(KEY_PLAYBACK_SPEED, speed.factor.toString()).apply()

    fun autoNextEnabled(): Boolean = prefs.getString(KEY_AUTO_NEXT, null)?.toBooleanStrictOrNull() ?: true

    fun setAutoNextEnabled(enabled: Boolean) = prefs.edit().putString(KEY_AUTO_NEXT, enabled.toString()).apply()

    /** Volume 0–200 (libVLC scale), default 100. */
    fun volume(): Int = prefs.getString(KEY_VOLUME, null)?.toIntOrNull()?.coerceIn(0, 200) ?: 100

    fun setVolume(volume: Int) = prefs.edit().putString(KEY_VOLUME, volume.coerceIn(0, 200).toString()).apply()

    fun chatVisible(): Boolean = prefs.getString(KEY_CHAT_VISIBLE, null)?.toBooleanStrictOrNull() ?: true

    fun setChatVisible(visible: Boolean) = prefs.edit().putString(KEY_CHAT_VISIBLE, visible.toString()).apply()

    /** Arrow-key seek step in seconds (10, 15, or 30), default 10. */
    fun seekStepSec(): Int = prefs.getString(KEY_SEEK_STEP, null)?.toIntOrNull()?.takeIf { it in SEEK_STEPS } ?: 10

    fun setSeekStepSec(sec: Int) {
        if (sec in SEEK_STEPS) prefs.edit().putString(KEY_SEEK_STEP, sec.toString()).apply()
    }

    /** Normalize volume (libVLC filter normvol), off by default. Applies to the next player created. */
    fun normalizeVolume(): Boolean = prefs.getString(KEY_NORMALIZE_VOLUME, null)?.toBooleanStrictOrNull() ?: false

    fun setNormalizeVolume(on: Boolean) = prefs.edit().putString(KEY_NORMALIZE_VOLUME, on.toString()).apply()

    companion object {
        const val PREFS_NAME = "player_ui"
        const val KEY_PLAYBACK_SPEED = "playback_speed"
        const val KEY_AUTO_NEXT = "auto_next"
        const val KEY_VOLUME = "volume"
        const val KEY_CHAT_VISIBLE = "chat_visible"
        const val KEY_SEEK_STEP = "seek_step_sec"
        const val KEY_NORMALIZE_VOLUME = "normalize_volume"
        val SEEK_STEPS = listOf(10, 15, 30)
    }
}

const val AUTO_NEXT_COUNTDOWN_SEC = 10

data class AutoNextState(val target: Vod, val remainingSec: Int)

fun shouldStartAutoNext(enabled: Boolean, stopHere: Boolean, hasNext: Boolean): Boolean =
    enabled && !stopHere && hasNext
