package io.github.blackwellcode.streamvault.desktop

/** Usable screen area (excluding the taskbar) in window units. */
data class ScreenArea(val x: Int, val y: Int, val width: Int, val height: Int)

/** Mini-player size: 16:9 video plus control bar. */
const val MINI_WIDTH = 520
const val MINI_HEIGHT = 364

/**
 * Top-left corner of the mini-player at the bottom right of [area], [margin] from the edge;
 * if the area is too small, never go past its left or top edge.
 */
fun miniWindowOrigin(area: ScreenArea, width: Int = MINI_WIDTH, height: Int = MINI_HEIGHT, margin: Int = 16): Pair<Int, Int> =
    (area.x + area.width - width - margin).coerceAtLeast(area.x) to
        (area.y + area.height - height - margin).coerceAtLeast(area.y)
