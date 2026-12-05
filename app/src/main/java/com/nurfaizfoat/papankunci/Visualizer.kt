package com.nurfaizfoat.papankunci

import android.content.Context

/** The animation drawn in the voice bar while dictating. */
enum class VisualizerStyle {
    DOT_MATRIX,
    WAVE,
}

/**
 * Persists the chosen visualizer and the colours for each style. Each style has
 * its own foreground and background so switching animations keeps both palettes.
 */
object VisualizerPrefs {
    private const val KEY_STYLE = "visualizer_style"
    private const val KEY_DOT_COLOR = "visualizer_dot_color"
    private const val KEY_DOT_BACKGROUND = "visualizer_dot_background"
    private const val KEY_WAVE_COLOR = "visualizer_wave_color"
    private const val KEY_WAVE_BACKGROUND = "visualizer_wave_background"

    fun style(context: Context): VisualizerStyle {
        val stored = prefs(context).getString(KEY_STYLE, null)
        return VisualizerStyle.entries.firstOrNull { it.name == stored }
            ?: VisualizerStyle.DOT_MATRIX
    }

    fun setStyle(context: Context, style: VisualizerStyle) {
        prefs(context).edit().putString(KEY_STYLE, style.name).apply()
    }

    fun color(context: Context, style: VisualizerStyle): Int =
        prefs(context).getInt(colorKey(style), context.getColor(R.color.recording))

    fun background(context: Context, style: VisualizerStyle): Int =
        prefs(context).getInt(backgroundKey(style), context.getColor(R.color.matrix_bg))

    fun setColor(context: Context, style: VisualizerStyle, color: Int) {
        prefs(context).edit().putInt(colorKey(style), opaque(color)).apply()
    }

    fun setBackground(context: Context, style: VisualizerStyle, color: Int) {
        prefs(context).edit().putInt(backgroundKey(style), opaque(color)).apply()
    }

    /** Copies the selected style and its colours onto a keyboard view. */
    fun applyTo(context: Context, view: KeyboardView) {
        val style = style(context)
        view.visualizerStyle = style
        view.visualizerColor = color(context, style)
        view.visualizerBackground = background(context, style)
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PapankunciImeService.PREFS, Context.MODE_PRIVATE)

    private fun colorKey(style: VisualizerStyle): String =
        if (style == VisualizerStyle.WAVE) KEY_WAVE_COLOR else KEY_DOT_COLOR

    private fun backgroundKey(style: VisualizerStyle): String =
        if (style == VisualizerStyle.WAVE) KEY_WAVE_BACKGROUND else KEY_DOT_BACKGROUND

    /** The panels look best with a solid colour, so ignore any alpha the user typed. */
    private fun opaque(color: Int): Int = color or 0xFF000000.toInt()
}
