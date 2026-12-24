package io.github.blackwellcode.streamvault

import android.content.Context
import android.content.SharedPreferences
import io.github.blackwellcode.streamvault.ui.AppTheme

/** Stores the chosen theme in its own unencrypted file, which holds nothing but the theme key. */
class ThemeStore(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences(FILE, Context.MODE_PRIVATE))

    fun load(): AppTheme = AppTheme.fromKey(prefs.getString(KEY_THEME, null))

    fun save(theme: AppTheme) {
        prefs.edit().putString(KEY_THEME, theme.key).apply()
    }

    private companion object {
        const val FILE = "streamvault_ui"
        const val KEY_THEME = "theme"
    }
}
