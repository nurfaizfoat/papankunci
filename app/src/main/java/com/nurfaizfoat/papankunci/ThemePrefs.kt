package com.nurfaizfoat.papankunci

import android.content.Context
import android.content.res.Configuration

/** Which palette the app and the keyboard use. */
enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK;

    /** The mode the header toggle moves to next. */
    fun next(): ThemeMode = entries[(ordinal + 1) % entries.size]
}

/**
 * Persists the light/dark choice. The framework only applies the system's
 * night bit, so [wrap] hands back a context whose configuration carries the
 * chosen one; the activity and the keyboard both resolve their colours from it.
 */
object ThemePrefs {
    private const val KEY_THEME = "theme_mode"

    fun mode(context: Context): ThemeMode {
        val stored = prefs(context).getString(KEY_THEME, null)
        return ThemeMode.entries.firstOrNull { it.name == stored } ?: ThemeMode.SYSTEM
    }

    fun setMode(context: Context, mode: ThemeMode) {
        prefs(context).edit().putString(KEY_THEME, mode.name).apply()
    }

    /** The night bit that will actually be used, given the saved mode. */
    fun nightMask(context: Context): Int = when (mode(context)) {
        ThemeMode.LIGHT -> Configuration.UI_MODE_NIGHT_NO
        ThemeMode.DARK -> Configuration.UI_MODE_NIGHT_YES
        ThemeMode.SYSTEM -> context.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK
    }

    /** [base] re-themed for the saved mode; unchanged when following the system. */
    fun wrap(base: Context): Context {
        if (mode(base) == ThemeMode.SYSTEM) return base
        val config = Configuration(base.resources.configuration)
        config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
            nightMask(base)
        return base.createConfigurationContext(config)
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PapankunciImeService.PREFS, Context.MODE_PRIVATE)
}
