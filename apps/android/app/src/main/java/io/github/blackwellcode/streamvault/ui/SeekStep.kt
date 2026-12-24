package io.github.blackwellcode.streamvault.ui

import android.content.Context
import android.content.SharedPreferences

enum class SeekStep(val label: String, val ms: Long) {
    S10("10 s", 10_000L), S15("15 s", 15_000L), S30("30 s", 30_000L),
}

fun seekStepOf(stored: String?): SeekStep =
    SeekStep.entries.firstOrNull { it.name == stored } ?: SeekStep.S10

class SeekStepStore(context: Context) {
    private val prefs: SharedPreferences = context.applicationContext
        .getSharedPreferences("player_ui", Context.MODE_PRIVATE)

    fun get(): SeekStep = seekStepOf(prefs.getString(KEY_SEEK_STEP, null))

    fun set(step: SeekStep) {
        prefs.edit().putString(KEY_SEEK_STEP, step.name).apply()
    }

    private companion object {
        const val KEY_SEEK_STEP = "seek_step"
    }
}

internal fun lockHintVisible(lastTapAtMs: Long, nowMs: Long, durationMs: Long = 3_000L): Boolean =
    lastTapAtMs > 0L && nowMs - lastTapAtMs < durationMs
