package io.github.blackwellcode.streamvault.player

import androidx.media3.common.Player
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The playback service is open to all installed apps; foreign ones must not control the player. */
class ControllerAccessTest {
    private val control = listOf(
        Player.COMMAND_PLAY_PAUSE, Player.COMMAND_PREPARE, Player.COMMAND_STOP,
        Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_MEDIA_ITEM, Player.COMMAND_SEEK_TO_NEXT,
        Player.COMMAND_SET_MEDIA_ITEM, Player.COMMAND_CHANGE_MEDIA_ITEMS, Player.COMMAND_SET_PLAYLIST_METADATA,
        Player.COMMAND_SET_SPEED_AND_PITCH, Player.COMMAND_SET_VOLUME, Player.COMMAND_SET_VIDEO_SURFACE,
        Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS, Player.COMMAND_RELEASE,
    )

    @Test fun foreignAppsOnlyRead() {
        val commands = ControllerAccess.playerCommands(trusted = false)
        control.forEach { assertFalse("command $it", commands.contains(it)) }
        assertTrue(commands.contains(Player.COMMAND_GET_METADATA))
    }

    @Test fun trustedControllersKeepFullControl() {
        val commands = ControllerAccess.playerCommands(trusted = true)
        control.forEach { assertTrue("command $it", commands.contains(it)) }
    }
}
