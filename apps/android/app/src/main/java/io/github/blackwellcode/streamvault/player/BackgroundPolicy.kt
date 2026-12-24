package io.github.blackwellcode.streamvault.player

import androidx.media3.common.C
import androidx.media3.common.Player

/** Rules for playback when the app becomes invisible. */
internal object BackgroundPolicy {
    /** After this long a pause in the background, the viewer slot is released. */
    const val PAUSE_RELEASE_MS = 5 * 60_000L

    /** After this long a playback in the background, the invisible picture is no longer decoded (battery). */
    const val VIDEO_OFF_MS = 60_000L

    /** Decides whether playback may continue when leaving the app. */
    fun keepPlayingOnStop(isPlaying: Boolean, inPip: Boolean, screenOn: Boolean): Boolean =
        isPlaying && (!inPip || !screenOn)

    /** Playback wanted, also while buffering or seeking (then isPlaying is briefly false). */
    fun wantsPlayback(playWhenReady: Boolean, playbackState: Int): Boolean =
        playWhenReady && playbackState != Player.STATE_IDLE && playbackState != Player.STATE_ENDED
}

/** Switches the video track off or back on (audio-only playback in the background). */
internal fun setVideoTrackEnabled(p: Player, enabled: Boolean) {
    val disabled = C.TRACK_TYPE_VIDEO in p.trackSelectionParameters.disabledTrackTypes
    if (disabled != enabled) return
    p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
        .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !enabled)
        .build()
}
