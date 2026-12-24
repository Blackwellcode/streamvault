package io.github.blackwellcode.streamvault.ui

import androidx.compose.ui.input.key.Key

enum class Shortcut {
    Reload,
    Back,
    Search,
}

/** Maps only the global app shortcuts. */
fun shortcutFor(key: Key, ctrl: Boolean, alt: Boolean): Shortcut? = when {
    key == Key.F5 && !ctrl && !alt -> Shortcut.Reload
    key == Key.Escape && !ctrl && !alt -> Shortcut.Back
    key == Key.DirectionLeft && !ctrl && alt -> Shortcut.Back
    key == Key.F && ctrl && !alt -> Shortcut.Search
    else -> null
}
