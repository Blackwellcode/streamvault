package io.github.blackwellcode.streamvault

import io.github.blackwellcode.streamvault.platform.Prefs
import io.github.blackwellcode.streamvault.ui.AppTheme

/** Saves the selected color palette in the desktop settings. */
class ThemeStore(private val prefs: Prefs = Prefs.named("theme")) {
    fun load(): AppTheme = AppTheme.fromKey(prefs.getString(KEY_THEME, null))

    fun save(theme: AppTheme) {
        prefs.edit().putString(KEY_THEME, theme.key).apply()
    }

    private companion object {
        const val KEY_THEME = "theme"
    }
}
