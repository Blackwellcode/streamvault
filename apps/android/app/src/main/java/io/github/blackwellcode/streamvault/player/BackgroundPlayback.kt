package io.github.blackwellcode.streamvault.player

import android.content.ComponentName
import android.content.Context
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture

/** Connects the active ViewModel player with the media session of the playback service. */
internal object BackgroundPlayback {
    var player: Player? = null
        private set

    /** Provides what the active player is currently showing (for clips from notification and tile). */
    private var targetProvider: (() -> ClipTarget?)? = null

    private val observers = mutableListOf<(Player?) -> Unit>()
    private var controllerFuture: ListenableFuture<MediaController>? = null

    fun addObserver(observer: (Player?) -> Unit) {
        observers += observer
        observer(player)
    }

    fun removeObserver(observer: (Player?) -> Unit) {
        observers -= observer
    }

    /** Clip target of the active player; null if nothing is running. */
    fun clipTarget(): ClipTarget? = if (player != null) targetProvider?.invoke() else null

    fun attach(context: Context, p: Player, target: () -> ClipTarget?) {
        player = p
        targetProvider = target
        observers.toList().forEach { it(p) }
        if (controllerFuture == null) {
            val appContext = context.applicationContext
            controllerFuture = MediaController.Builder(
                appContext,
                SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java)),
            ).buildAsync()
        }
    }

    fun detach(p: Player) {
        if (player !== p) return
        player = null
        targetProvider = null
        observers.toList().forEach { it(null) }
        controllerFuture?.let(MediaController::releaseFuture)
        controllerFuture = null
    }
}
