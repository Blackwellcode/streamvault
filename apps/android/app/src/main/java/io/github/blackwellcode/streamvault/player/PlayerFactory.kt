package io.github.blackwellcode.streamvault.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import okhttp3.OkHttpClient

/** Player for VODs and live streams alike; [leveling] is required so that “Normalize volume” applies to both. */
@OptIn(UnstableApi::class)
internal fun newPlayer(
    context: Context,
    media: OkHttpClient,
    leveling: PlayerLeveling,
    listener: Player.Listener,
    configure: ExoPlayer.Builder.() -> Unit = {},
): ExoPlayer {
    val player = ExoPlayer.Builder(context)
        .setMediaSourceFactory(DefaultMediaSourceFactory(context).setDataSourceFactory(OkHttpDataSource.Factory(media)))
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_NETWORK)
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
            true,
        )
        .apply(configure)
        .build()
    player.addListener(listener)
    leveling.attach(player)
    return player
}

/** Counterpart to [newPlayer]. */
internal fun ExoPlayer.shutDown(leveling: PlayerLeveling, listener: Player.Listener) {
    BackgroundPlayback.detach(this)
    removeListener(listener)
    leveling.detach(this)
    release()
}
