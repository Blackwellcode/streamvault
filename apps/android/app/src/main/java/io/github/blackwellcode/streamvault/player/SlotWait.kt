package io.github.blackwellcode.streamvault.player

import androidx.media3.common.Player

/** Decisions around waiting for a viewer slot, without a player or server. */
object SlotWait {
    /** “Try now” only shortens the wait and keeps the choice made there; after an error, the tap means play. */
    fun startsAfterRetry(phase: PlayerPhase, startsWhenGranted: Boolean): Boolean =
        phase !is PlayerPhase.Busy || startsWhenGranted

    /**
     * Back in the app: a finished video needs no slot until it is played again.
     * [mediaStale]: the player still holds the previous part, its end says nothing about the open VOD.
     */
    fun claimsOnReturn(playbackState: Int?, mediaStale: Boolean): Boolean =
        mediaStale || playbackState != Player.STATE_ENDED
}
