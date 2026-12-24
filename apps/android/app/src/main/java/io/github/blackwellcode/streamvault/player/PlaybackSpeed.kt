package io.github.blackwellcode.streamvault.player

import android.content.Context
import android.content.SharedPreferences

/**
 * Supported playback speeds of the VOD player.
 */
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

/**
 * Stores the selected playback speed under `playback_speed`
 * in the SharedPreferences `player_ui` (like `ChatModeStore`).
 */
class PlaybackSpeedStore(private val prefs: SharedPreferences) {

    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
    )

    fun get(): PlaybackSpeed = when (val raw = prefs.all[KEY_PLAYBACK_SPEED]) {
        is Float -> PlaybackSpeed.fromFactor(raw)
        is Number -> PlaybackSpeed.fromFactor(raw.toFloat())
        is String -> PlaybackSpeed.fromFactor(raw.toFloatOrNull())
        else -> PlaybackSpeed.Normal
    }

    fun set(speed: PlaybackSpeed) {
        prefs.edit().putFloat(KEY_PLAYBACK_SPEED, speed.factor).apply()
    }

    companion object {
        const val PREFS_NAME = "player_ui"
        const val KEY_PLAYBACK_SPEED = "playback_speed"
    }
}
