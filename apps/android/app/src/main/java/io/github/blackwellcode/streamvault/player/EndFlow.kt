package io.github.blackwellcode.streamvault.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import io.github.blackwellcode.streamvault.data.Vod

/** What follows the end of a VOD: the countdown to the next part or the end view with “Watch again”. */
internal class EndFlow(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<PlayerUiState>,
    /** `Player.STATE_*` of the current player; null without a player. */
    private val playbackState: () -> Int?,
    /** The player still holds the previous part. */
    private val mediaStale: () -> Boolean,
    private val openNext: (Vod, inBackground: Boolean) -> Unit,
) {
    private var countdown: Job? = null

    /** The player is at the end of the open VOD (not still on the previous part). */
    private fun atEnd(): Boolean = !SlotWait.claimsOnReturn(playbackState(), mediaStale())

    /** The player reached the end; [stopHere] = the sleep timer wants no next part. */
    fun onEnded(next: Vod?, stopHere: Boolean, inBackground: Boolean) {
        cancelAutoNext()
        if (next == null || !shouldStartAutoNext(state.value.autoNextEnabled, stopHere, hasNext = true)) return
        countdown = scope.launch {
            // Do not advance to the next item from within the player listener.
            yield()
            for (remaining in autoNextCountdownSec(inBackground) downTo 1) {
                state.update { it.copy(autoNext = AutoNextState(next, remaining)) }
                delay(1_000)
            }
            state.update { it.copy(autoNext = null) }
            countdown = null
            openNext(next, inBackground)
        }
        // The end view must not flash before the first countdown second.
        state.update { it.copy(ended = false) }
    }

    /** No automatic change (any more); at the end of the VOD the end view appears instead. */
    fun cancelAutoNext() {
        countdown?.cancel()
        countdown = null
        state.update { it.copy(autoNext = null, ended = atEnd()) }
    }

    /** “Watch again”: [claim] requests a new slot; the end view goes away once the player jumps to the start. */
    fun replay(claim: () -> Unit) {
        if (!atEnd()) return
        cancelAutoNext()
        claim()
    }

    /** App visible again; true = watched to the end, so no slot is needed until playback really continues. */
    fun onReturn(slotRequested: Boolean): Boolean {
        if (!atEnd()) return false
        if (!slotRequested && state.value.phase !is PlayerPhase.Error) {
            // “Watch again” was interrupted by leaving the app: back to the end view.
            state.update { it.copy(phase = PlayerPhase.Ready) }
        }
        return true
    }
}
