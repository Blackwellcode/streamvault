package io.github.blackwellcode.streamvault.player

import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi

/**
 * What a connected media controller may do. The playback service is open to every installed app, so only
 * our own app, the media notification and controllers trusted by the system (e.g. system UI, Bluetooth)
 * may control playback. Others may look, but not play, seek or replace the media with their own URL.
 */
internal object ControllerAccess {
    @OptIn(UnstableApi::class)
    fun playerCommands(trusted: Boolean): Player.Commands =
        Player.Commands.Builder().apply { if (trusted) addAllCommands() else addAllReadOnlyCommands() }.build()
}
