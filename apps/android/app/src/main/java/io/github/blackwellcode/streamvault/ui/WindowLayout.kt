package io.github.blackwellcode.streamvault.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration

/**
 * Window size case; also covers both displays of a foldable.
 * Always based on window size in dp, never the device.
 */
enum class WindowLayout {
    /** Width < 600 dp: single column. */
    Narrow,

    /** Height < 480 dp: landscape, hide system bars. */
    LowLandscape,

    /** Width ≥ 600 dp and height ≥ 480 dp: grid/multi-column. */
    Wide,
}

/**
 * Pure mapping from window size (dp) to layout. Height takes precedence over width:
 * a short landscape window stays LowLandscape even when it is wide.
 */
fun windowLayoutOf(widthDp: Int, heightDp: Int): WindowLayout = when {
    heightDp < 480 -> WindowLayout.LowLandscape
    widthDp >= 600 -> WindowLayout.Wide
    else -> WindowLayout.Narrow
}

/** Window layout from the current configuration. */
@Composable
fun rememberWindowLayout(): WindowLayout {
    val configuration = LocalConfiguration.current
    return windowLayoutOf(configuration.screenWidthDp, configuration.screenHeightDp)
}
