package io.github.blackwellcode.streamvault.player

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import io.github.blackwellcode.streamvault.MainActivity
import io.github.blackwellcode.streamvault.StreamVaultApp
import io.github.blackwellcode.streamvault.R

/** Exposes the current playback as a media session for Android, with a Clip button in the notification. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private val playerObserver: (androidx.media3.common.Player?) -> Unit = { player ->
        if (player == null) {
            session?.release()
            session = null
        } else {
            val current = session
            if (current == null) {
                val activityIntent = Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                val activity = PendingIntent.getActivity(
                    this,
                    0,
                    activityIntent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                session = MediaSession.Builder(this, player)
                    .setSessionActivity(activity)
                    .setCallback(ClipSessionCallback())
                    .setBitmapLoader(bitmapLoader())
                    .setMediaButtonPreferences(ImmutableList.of(clipButton()))
                    .build()
            } else {
                current.player = player
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        BackgroundPlayback.addObserver(playerObserver)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (session?.player?.playWhenReady != true) stopSelf()
    }

    override fun onDestroy() {
        BackgroundPlayback.removeObserver(playerObserver)
        session?.release()
        session = null
        super.onDestroy()
    }

    /** Streamer image in the media notification. */
    private fun bitmapLoader(): BitmapLoader {
        val app = application as StreamVaultApp
        return CacheBitmapLoader(app.pictures.loader(app.appScope, DataSourceBitmapLoader.Builder(this).build()))
    }

    @OptIn(UnstableApi::class)
    private fun clipButton(): CommandButton = CommandButton.Builder(CommandButton.ICON_UNDEFINED)
        .setCustomIconResId(R.drawable.ic_clip)
        .setDisplayName("Clip")
        .setSessionCommand(CLIP_COMMAND)
        .setSlots(CommandButton.SLOT_OVERFLOW)
        .build()

    /** Allows the clip command and runs it on the running player. */
    @OptIn(UnstableApi::class)
    private inner class ClipSessionCallback : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            // Clipping creates something on the server, and the player sends requests with our session:
            // only our own notification and trusted controllers (our own app, system UI) may do that.
            val trusted = session.isMediaNotificationController(controller) || controller.isTrusted
            val accepted = MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
            if (trusted) {
                accepted.setAvailableSessionCommands(
                    MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(CLIP_COMMAND).build(),
                )
            }
            return accepted
                .setAvailablePlayerCommands(ControllerAccess.playerCommands(trusted))
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (customCommand.customAction != CLIP_ACTION) {
                return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
            }
            val app = application as StreamVaultApp
            val result = ClipTrigger.fire(app.clips, BackgroundPlayback.clipTarget(), BackgroundPlayback.player)
            Toast.makeText(this@PlaybackService, ClipTrigger.message(result), Toast.LENGTH_SHORT).show()
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    private companion object {
        const val CLIP_ACTION = "io.github.blackwellcode.streamvault.CLIP"
        val CLIP_COMMAND = SessionCommand(CLIP_ACTION, Bundle.EMPTY)
    }
}
