package io.github.blackwellcode.streamvault.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged

/**
 * Keeps keyboard focus in the player: if a just-clicked button disappears (bars in fullscreen, "Latest"),
 * focus would otherwise be lost and no player key would arrive any more.
 */
@Composable
internal fun Modifier.keepPlayerFocus(focus: FocusRequester): Modifier {
    var inside by remember { mutableStateOf(false) }
    val windowFocused = LocalWindowFocused.current
    LaunchedEffect(inside, windowFocused) { if (!inside && windowFocused) focus.requestFocus() }
    return onFocusChanged { inside = it.hasFocus }.focusRequester(focus)
}
