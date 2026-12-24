package io.github.blackwellcode.streamvault.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Icons of the mobile web view (Lucide paths).
 * Paths are copied verbatim from the table; Compose applies color via tint.
 */
object VaultIcons {

    private const val VIEW = 24f

    private fun stroked(name: String, strokeWidth: Float, vararg paths: String): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = VIEW.dp,
            defaultHeight = VIEW.dp,
            viewportWidth = VIEW,
            viewportHeight = VIEW,
        ).apply {
            paths.forEach { path ->
                addPath(
                    pathData = addPathNodes(path),
                    fill = null,
                    stroke = SolidColor(Color.Black),
                    strokeLineWidth = strokeWidth,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()

    private fun filled(name: String, vararg paths: String): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = VIEW.dp,
            defaultHeight = VIEW.dp,
            viewportWidth = VIEW,
            viewportHeight = VIEW,
        ).apply {
            paths.forEach { path ->
                addPath(
                    pathData = addPathNodes(path),
                    fill = SolidColor(Color.Black),
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()

    val Home: ImageVector = stroked(
        name = "Home",
        strokeWidth = 2f,
        "M3 9l9-7 9 7v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z",
        "M9 22V12h6v10",
    )

    val Lock: ImageVector = stroked(
        name = "Lock",
        strokeWidth = 2f,
        "M5 11h14v10H5z",
        "M8 11V7a4 4 0 0 1 8 0v4",
    )

    /** Hard drive: local VODs. */
    val HardDrive: ImageVector = stroked(
        name = "HardDrive",
        strokeWidth = 2f,
        "M22 12H2",
        "M5.45 5.11L2 12v6a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2v-6l-3.45-6.89A2 2 0 0 0 16.76 4H7.24a2 2 0 0 0-1.79 1.11z",
        "M6 16h.01",
        "M10 16h.01",
    )

    /** Scissors: create clip. */
    val Scissors: ImageVector = stroked(
        name = "Scissors",
        strokeWidth = 2f,
        "M9 6a3 3 0 1 1-6 0 3 3 0 1 1 6 0",
        "M9 18a3 3 0 1 1-6 0 3 3 0 1 1 6 0",
        "M20 4L8.12 15.88",
        "M14.47 14.48L20 20",
        "M8.12 8.12L12 12",
    )

    val Live: ImageVector = stroked(
        name = "Live",
        strokeWidth = 2f,
        "M14 12a2 2 0 1 1-4 0 2 2 0 1 1 4 0",
        "M16.24 7.76a6 6 0 0 1 0 8.49m-8.48-.01a6 6 0 0 1 0-8.49m11.31-2.82a10 10 0 0 1 0 14.14m-14.14 0a10 10 0 0 1 0-14.14",
    )

    val Logout: ImageVector = stroked(
        name = "Logout",
        strokeWidth = 2f,
        "M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4",
        "M16 17l5-5-5-5",
        "M21 12H9",
    )

    /** Arrow in lists (stroke 2). */
    val ChevronRight: ImageVector = stroked(
        name = "ChevronRight",
        strokeWidth = 2f,
        "M9 18l6-6-6-6",
    )

    /** Arrow in buttons (stroke 2.5). */
    val ChevronRightStrong: ImageVector = stroked(
        name = "ChevronRightStrong",
        strokeWidth = 2.5f,
        "M9 18l6-6-6-6",
    )

    val ChevronLeft: ImageVector = stroked(
        name = "ChevronLeft",
        strokeWidth = 2.5f,
        "M15 18l-6-6 6-6",
    )

    val ArrowUp: ImageVector = stroked(
        name = "ArrowUp",
        strokeWidth = 2.5f,
        "M12 19V5",
        "M5 12l7-7 7 7",
    )

    val ArrowDown: ImageVector = stroked(
        name = "ArrowDown",
        strokeWidth = 2.5f,
        "M12 5v14",
        "M19 12l-7 7-7-7",
    )

    val ArrowLeft: ImageVector = stroked(
        name = "ArrowLeft",
        strokeWidth = 2.5f,
        "M19 12H5",
        "M12 19l-7-7 7-7",
    )

    val Close: ImageVector = filled(
        name = "Close",
        "M19 6.41L17.59 5 12 10.59 6.41 5 5 6.41 10.59 12 5 17.59 6.41 19 12 13.41 17.59 19 19 17.59 13.41 12z",
    )

    /** Skip backward and forward; space in the middle holds the seconds. */
    val RotateBack: ImageVector = stroked(
        name = "RotateBack",
        strokeWidth = 1.8f,
        "M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8",
        "M3 3v5h5",
    )

    val RotateForward: ImageVector = stroked(
        name = "RotateForward",
        strokeWidth = 1.8f,
        "M21 12a9 9 0 1 1-9-9c2.52 0 4.93 1 6.74 2.74L21 8",
        "M21 3v5h-5",
    )

    val ChatBubble: ImageVector = stroked(
        name = "ChatBubble",
        strokeWidth = 2f,
        "M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z",
    )

    val Pause: ImageVector = filled(
        name = "Pause",
        "M7 4h2a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1H7a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1z",
        "M15 4h2a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1h-2a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1z",
    )

    val Play: ImageVector = filled(
        name = "Play",
        "M6 4l14 8-14 8z",
    )

    val Volume: ImageVector = stroked(
        name = "Volume",
        strokeWidth = 2f,
        "M11 5 6 9H2v6h4l5 4V5z",
        "M19.07 4.93a10 10 0 0 1 0 14.14M15.54 8.46a5 5 0 0 1 0 7.07",
    )

    val VolumeOff: ImageVector = stroked(
        name = "VolumeOff",
        strokeWidth = 2f,
        "M11 5 6 9H2v6h4l5 4V5z",
        "M23 9l-6 6",
        "M17 9l6 6",
    )

    /** Picture-in-picture, replaces “Cast to TV”. */
    val Pip: ImageVector = stroked(
        name = "Pip",
        strokeWidth = 2f,
        "M4 4h16a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2z",
        "M13 12h6a1 1 0 0 1 1 1v4a1 1 0 0 1-1 1h-6a1 1 0 0 1-1-1v-4a1 1 0 0 1 1-1z",
    )

    /** Fill screen (Lucide maximize). */
    val Fill: ImageVector = stroked(
        name = "Fill",
        strokeWidth = 2f,
        "M8 3H5a2 2 0 0 0-2 2v3",
        "M21 8V5a2 2 0 0 0-2-2h-3",
        "M3 16v3a2 2 0 0 0 2 2h3",
        "M16 21h3a2 2 0 0 0 2-2v-3",
    )

    /** Fit to screen (Lucide minimize). */
    val Fit: ImageVector = stroked(
        name = "Fit",
        strokeWidth = 2f,
        "M8 3v3a2 2 0 0 1-2 2H3",
        "M21 8h-3a2 2 0 0 1-2-2V3",
        "M3 16h3a2 2 0 0 1 2 2v3",
        "M16 21v-3a2 2 0 0 1 2-2h3",
    )

    /** Gear for player settings (Lucide settings, stroke 2). */
    val Settings: ImageVector = stroked(
        name = "Settings",
        strokeWidth = 2f,
        "M12.22 2h-.44a2 2 0 0 0-2 2v.18a2 2 0 0 1-1 1.73l-.43.25a2 2 0 0 1-2 0l-.15-.08a2 2 0 0 0-2.73.73l-.22.38a2 2 0 0 0 .73 2.73l.15.1a2 2 0 0 1 1 1.72v.51a2 2 0 0 1-1 1.74l-.15.09a2 2 0 0 0-.73 2.73l.22.38a2 2 0 0 0 2.73.73l.15-.08a2 2 0 0 1 2 0l.43.25a2 2 0 0 1 1 1.73V20a2 2 0 0 0 2 2h.44a2 2 0 0 0 2-2v-.18a2 2 0 0 1 1-1.73l.43-.25a2 2 0 0 1 2 0l.15.08a2 2 0 0 0 2.73-.73l.22-.39a2 2 0 0 0-.73-2.73l-.15-.08a2 2 0 0 1-1-1.74v-.5a2 2 0 0 1 1-1.74l.15-.09a2 2 0 0 0 .73-2.73l-.22-.38a2 2 0 0 0-2.73-.73l-.15.08a2 2 0 0 1-2 0l-.43-.25a2 2 0 0 1-1-1.73V4a2 2 0 0 0-2-2z",
        "M15 12a3 3 0 1 1-6 0 3 3 0 1 1 6 0",
    )

    /** Checkmark for selected options (Lucide check). */

    /** Window buttons, thin stroke like on Windows. */
    val WindowMinimize: ImageVector = stroked(name = "WindowMinimize", strokeWidth = 1.6f, "M4 12h16")
    val WindowMaximize: ImageVector = stroked(name = "WindowMaximize", strokeWidth = 1.6f, "M5 5h14v14H5z")
    val WindowRestore: ImageVector = stroked(name = "WindowRestore", strokeWidth = 1.6f, "M4 9h11v11H4z", "M9 9V4h11v11h-5")

    /** Close as line icon (Lucide x). */
    val CloseLine: ImageVector = stroked(name = "CloseLine", strokeWidth = 2f, "M18 6 6 18", "M6 6l12 12")

    /** Previous video (Lucide skip-back). */
    val SkipBack: ImageVector = stroked(name = "SkipBack", strokeWidth = 2f, "M19 20 9 12l10-8v16z", "M5 19V5")

    /** Next video (Lucide skip-forward). */
    val SkipForward: ImageVector = stroked(name = "SkipForward", strokeWidth = 2f, "M5 4l10 8-10 8V4z", "M19 5v14")

    /** Subscription alert. */
    val Star: ImageVector = stroked(
        name = "Star",
        strokeWidth = 2f,
        "M12 2.8l2.7 5.4 5.9.9-4.3 4.2 1 5.9-5.3-2.8-5.3 2.8 1-5.9-4.3-4.2 5.9-.9z",
    )

    val StarFilled: ImageVector = filled(name = "StarFilled", "M12 2.8l2.7 5.4 5.9.9-4.3 4.2 1 5.9-5.3-2.8-5.3 2.8 1-5.9-4.3-4.2 5.9-.9z")

    /** Notification (Lucide bell). */
    val Bell: ImageVector = stroked(name = "Bell", strokeWidth = 2f, "M6 8a6 6 0 0 1 12 0c0 7 3 9 3 9H3s3-2 3-9", "M10.3 21a1.94 1.94 0 0 0 3.4 0")

    /** Recording: filled dot. */
    val Record: ImageVector = filled(name = "Record", "M12 4a8 8 0 1 0 0 16 8 8 0 1 0 0-16z")

    /** Twitch browser (Lucide twitch). */
    val Twitch: ImageVector = stroked(name = "Twitch", strokeWidth = 2f, "M21 2H3v16h5v4l4-4h5l4-4V2z", "M11 11V7", "M16 11V7")

    /** Gift subscription (Lucide gift). */
    val Gift: ImageVector = stroked(
        name = "Gift",
        strokeWidth = 2f,
        "M4 8h16a1 1 0 0 1 1 1v2a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V9a1 1 0 0 1 1-1z",
        "M12 8v13",
        "M19 12v7a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2v-7",
        "M7.5 8a2.5 2.5 0 0 1 0-5A4.8 8 0 0 1 12 8a4.8 8 0 0 1 4.5-5 2.5 2.5 0 0 1 0 5",
    )

    /** Raid (Lucide users). */
    val Users: ImageVector = stroked(
        name = "Users",
        strokeWidth = 2f,
        "M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2",
        "M5 7a4 4 0 1 0 8 0a4 4 0 1 0-8 0",
        "M22 21v-2a4 4 0 0 0-3-3.87",
        "M16 3.13a4 4 0 0 1 0 7.75",
    )

    /** Watch streak (Lucide flame). */
    val Flame: ImageVector = stroked(
        name = "Flame",
        strokeWidth = 2f,
        "M8.5 14.5A2.5 2.5 0 0 0 11 12c0-1.38-.5-2-1-3-1.072-2.143-.224-4.054 2-6 .5 2.5 2 4.9 4 6.5 2 1.6 3 3.5 3 5.5a7 7 0 1 1-14 0c0-1.153.433-2.294 1-3a2.5 2.5 0 0 0 2.5 2.5z",
    )

    /** Announcement (Lucide megaphone). */
    val Megaphone: ImageVector = stroked(
        name = "Megaphone",
        strokeWidth = 2f,
        "M3 11l18-5v12L3 14v-3z",
        "M11.6 16.8a3 3 0 1 1-5.8-1.6",
    )

    /** Other alert (Lucide info). */
    val Info: ImageVector = stroked(
        name = "Info",
        strokeWidth = 2f,
        "M2 12a10 10 0 1 0 20 0a10 10 0 1 0-20 0",
        "M12 16v-4",
        "M12 8h.01",
    )

    /** Theme picker (Lucide palette). */
    val Palette: ImageVector = stroked(
        name = "Palette",
        strokeWidth = 2f,
        "M12 22a1 1 0 0 1 0-20 10 9 0 0 1 10 9 5 5 0 0 1-5 5h-2.25a1.75 1.75 0 0 0-1.4 2.8l.3.4a1.75 1.75 0 0 1-1.4 2.8z",
        "M13.5 6.5h.01",
        "M17.5 10.5h.01",
        "M8.5 7.5h.01",
        "M6.5 12.5h.01",
    )

    /** Check mark for the active theme (Lucide check). */
    val Check: ImageVector = stroked(name = "Check", strokeWidth = 2.5f, "M20 6 9 17l-5-5")

    /** Viewer count on live cards (Lucide eye). */
    val Eye: ImageVector = stroked(
        name = "Eye",
        strokeWidth = 2.2f,
        "M2.062 12.348a1 1 0 0 1 0-.696 10.75 10.75 0 0 1 19.876 0 1 1 0 0 1 0 .696 10.75 10.75 0 0 1-19.876 0",
        "M15 12a3 3 0 1 1-6 0 3 3 0 0 1 6 0",
    )

    /** Refresh (Lucide “refresh-cw”). */
    val Refresh: ImageVector = stroked(
        name = "Refresh",
        strokeWidth = 2f,
        "M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8",
        "M21 3v5h-5",
        "M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16",
        "M8 16H3v5",
    )

    /** Search (Lucide search). */
    val Search: ImageVector = stroked(
        name = "Search",
        strokeWidth = 2f,
        "M19 11a8 8 0 1 1-16 0 8 8 0 1 1 16 0",
        "m21 21-4.3-4.3",
    )

    /** Admin area (Lucide shield). */
    val Shield: ImageVector = stroked(
        name = "Shield",
        strokeWidth = 2f,
        "M20 13c0 5-3.5 7.5-7.66 8.95a1 1 0 0 1-.67-.01C7.5 20.5 4 18 4 13V6a1 1 0 0 1 1-1c2 0 4.5-1.2 6.24-2.72a1.17 1.17 0 0 1 1.52 0C14.51 3.81 17 5 19 5a1 1 0 0 1 1 1z",
    )
}
