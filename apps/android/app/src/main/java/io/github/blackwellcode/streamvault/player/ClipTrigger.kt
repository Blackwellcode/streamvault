package io.github.blackwellcode.streamvault.player

import androidx.media3.common.C
import androidx.media3.common.Player

/** What is currently running and can be clipped. */
sealed interface ClipTarget {
    data class Live(val channel: String) : ClipTarget
    data class Vod(val channel: String, val filename: String) : ClipTarget
}

enum class ClipTriggerResult { Started, Busy, NothingPlaying }

/**
 * Trigger a clip without a player UI (media notification, quick tile):
 * takes the running player from [BackgroundPlayback] and starts the matching clip.
 */
object ClipTrigger {

    /**
     * Seconds between playback position and live edge; null without live playback or without a measured value.
     * [durationMs] is the length of the live window, [liveOffsetMs] the offset reported by the player.
     */
    fun behindSec(isLive: Boolean, durationMs: Long, positionMs: Long, liveOffsetMs: Long): Double? {
        if (!isLive) return null
        val offsetMs = if (durationMs != C.TIME_UNSET && durationMs > 0L) durationMs - positionMs else liveOffsetMs
        if (offsetMs == C.TIME_UNSET || offsetMs <= 0L) return null
        return offsetMs / 1000.0
    }

    fun liveBehindSec(p: Player): Double? =
        behindSec(p.isCurrentMediaItemLive, p.duration, p.currentPosition, p.currentLiveOffset)

    /** Starts a clip for [target] at the position of [player]. */
    fun fire(clips: ClipController, target: ClipTarget?, player: Player?): ClipTriggerResult {
        if (target == null || player == null) return ClipTriggerResult.NothingPlaying
        if (clips.busy) return ClipTriggerResult.Busy
        val started = when (target) {
            is ClipTarget.Live -> clips.clipLive(target.channel, liveBehindSec(player))
            is ClipTarget.Vod -> clips.clipVod(target.channel, target.filename, player.currentPosition.coerceAtLeast(0L) / 1000.0)
        }
        return if (started) ClipTriggerResult.Started else ClipTriggerResult.Busy
    }

    /** Short feedback for toasts. */
    fun message(result: ClipTriggerResult): String = when (result) {
        ClipTriggerResult.Started -> "Clip is being created…"
        ClipTriggerResult.Busy -> "A clip is already running"
        ClipTriggerResult.NothingPlaying -> "Nothing is currently running in StreamVault"
    }
}
