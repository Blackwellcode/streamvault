package io.github.blackwellcode.streamvault.player

import android.content.Context
import android.content.SharedPreferences
import io.github.blackwellcode.streamvault.data.Vod

const val AUTO_NEXT_COUNTDOWN_SEC = 10

data class AutoNextState(val target: Vod, val remainingSec: Int)

class AutoNextStore(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PlaybackSpeedStore.PREFS_NAME, Context.MODE_PRIVATE),
    )

    fun isEnabled(): Boolean = prefs.getBoolean(KEY_AUTO_NEXT, true)

    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_NEXT, enabled).apply()
    }

    companion object {
        const val KEY_AUTO_NEXT = "auto_next"
    }
}

fun shouldStartAutoNext(enabled: Boolean, stopHere: Boolean, hasNext: Boolean): Boolean =
    enabled && !stopHere && hasNext

/** In the background without countdown: nobody sees it there, and with a dark screen it can be greatly delayed. */
fun autoNextCountdownSec(inBackground: Boolean): Int = if (inBackground) 0 else AUTO_NEXT_COUNTDOWN_SEC
