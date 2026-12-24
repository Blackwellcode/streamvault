package io.github.blackwellcode.streamvault.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo

enum class WidthClass { Compact, Standard, Wide, UltraWide }

fun widthClassOf(widthDp: Int): WidthClass = when {
    widthDp < 960 -> WidthClass.Compact
    widthDp < 1600 -> WidthClass.Standard
    widthDp < 2200 -> WidthClass.Wide
    else -> WidthClass.UltraWide
}

/**
 * Phone layout with a floating bar. A half-width desktop window (around 940 dp) does not count,
 * otherwise the bar would cover the cards; below the minimum window size it remains the fallback.
 */
fun phoneLayoutOf(widthDp: Int): Boolean = widthDp < 700

@Composable
fun rememberPhoneLayout(): Boolean = phoneLayoutOf(rememberWindowWidthDp())

@Composable
fun rememberWindowWidthDp(): Int {
    val size = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    return with(density) { size.width.toDp().value.toInt() }
}

enum class WindowLayout { Narrow, LowLandscape, Wide }

fun windowLayoutOf(widthDp: Int, heightDp: Int): WindowLayout = when {
    heightDp < 480 -> WindowLayout.LowLandscape
    widthDp >= 600 -> WindowLayout.Wide
    else -> WindowLayout.Narrow
}

@Composable
fun rememberWindowLayout(): WindowLayout {
    val size = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    return with(density) {
        windowLayoutOf(size.width.toDp().value.toInt(), size.height.toDp().value.toInt())
    }
}
