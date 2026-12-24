package io.github.blackwellcode.streamvault.player

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import io.github.blackwellcode.streamvault.StreamVaultApp

/** Quick tile “Clip”: clips whatever is currently running in StreamVault, without opening the app. */
class ClipTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        val playing = BackgroundPlayback.clipTarget() != null
        tile.state = if (playing) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.subtitle = if (playing) "Clip now" else "Nothing is running"
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        val app = application as StreamVaultApp
        val result = ClipTrigger.fire(app.clips, BackgroundPlayback.clipTarget(), BackgroundPlayback.player)
        Toast.makeText(this, ClipTrigger.message(result), Toast.LENGTH_SHORT).show()
        // Without notification permission, Android suppresses the toast: also show the result on the tile.
        qsTile?.let { tile ->
            tile.state = if (result == ClipTriggerResult.NothingPlaying) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
            tile.subtitle = when (result) {
                ClipTriggerResult.Started -> "Clip is running…"
                ClipTriggerResult.Busy -> "Already running"
                ClipTriggerResult.NothingPlaying -> "Nothing is running"
            }
            tile.updateTile()
        }
    }
}
