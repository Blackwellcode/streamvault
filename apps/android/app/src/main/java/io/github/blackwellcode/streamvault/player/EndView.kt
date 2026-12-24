package io.github.blackwellcode.streamvault.player

/** What is offered at the end of a VOD. */
enum class EndView { Replay, ReplayAndNext }

/** null = no end view: the video is still running, loading, showing a notice, or changing by itself. */
fun endViewOf(state: PlayerUiState, hasNextPart: Boolean): EndView? = when {
    !state.ended || state.autoNext != null || state.phase != PlayerPhase.Ready -> null
    hasNextPart -> EndView.ReplayAndNext
    else -> EndView.Replay
}
