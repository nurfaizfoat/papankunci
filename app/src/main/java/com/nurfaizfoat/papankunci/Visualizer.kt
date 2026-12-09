package com.nurfaizfoat.papankunci

import android.content.Context
import android.graphics.Color
import kotlin.math.PI
import kotlin.math.cos

/** The animation drawn in the voice bar while dictating. */
enum class VisualizerStyle {
    DOT_MATRIX,
    WAVE,
    GLOW,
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
    private const val KEY_GLOW_COLOR = "visualizer_glow_color"
    private const val KEY_GLOW_BACKGROUND = "visualizer_glow_background"
    private const val KEY_GLOW_PALETTE = "visualizer_glow_palette"

    /** The glow blends this many colours, in order, around the border. */
    const val GLOW_COLOURS = 4

    fun style(context: Context): VisualizerStyle {
        val stored = prefs(context).getString(KEY_STYLE, null)
        return VisualizerStyle.entries.firstOrNull { it.name == stored }
            ?: VisualizerStyle.DOT_MATRIX
    }

    fun setStyle(context: Context, style: VisualizerStyle) {
        prefs(context).edit().putString(KEY_STYLE, style.name).apply()
    }

    fun color(context: Context, style: VisualizerStyle): Int =
        prefs(context).getInt(
            colorKey(style),
            context.getColor(if (style == VisualizerStyle.GLOW) R.color.glow else R.color.recording),
        )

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
        view.visualizerPalette =
            if (style == VisualizerStyle.GLOW) glowColours(context) else IntArray(0)
    }

    /**
     * The glow's blend colours, always [GLOW_COLOURS] long. It used to be derived
     * from one colour, so the extra three are generated from that base until the
     * user edits them.
     */
    fun glowColours(context: Context): IntArray {
        val stored = prefs(context).getString(KEY_GLOW_PALETTE, null)
            ?.split(',')
            ?.mapNotNull { it.trim().toIntOrNull() }
        if (stored != null && stored.size == GLOW_COLOURS) return stored.toIntArray()
        return defaultGlowColours(color(context, VisualizerStyle.GLOW))
    }

    fun setGlowColour(context: Context, index: Int, color: Int) {
        val colours = glowColours(context).toMutableList()
        if (index !in colours.indices) return
        colours[index] = opaque(color)
        prefs(context).edit()
            .putString(KEY_GLOW_PALETTE, colours.joinToString(","))
            .apply()
    }

    /** Four hues around the base colour, matching the beam's original look. */
    private fun defaultGlowColours(base: Int): IntArray {
        val hsv = FloatArray(3)
        Color.colorToHSV(base, hsv)
        return IntArray(GLOW_COLOURS) { index ->
            val angle = 2.0 * PI * index / GLOW_COLOURS
            val wave = (0.5 + 0.5 * cos(angle)).toFloat()
            val hue = (hsv[0] + 30f * (2f * wave - 1f) + 360f) % 360f
            Color.HSVToColor(
                floatArrayOf(
                    hue,
                    (hsv[1] * (0.90f + 0.10f * wave)).coerceIn(0f, 1f),
                    (hsv[2] * (0.92f + 0.08f * wave)).coerceIn(0f, 1f),
                ),
            )
        }
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PapankunciImeService.PREFS, Context.MODE_PRIVATE)

    private fun colorKey(style: VisualizerStyle): String = when (style) {
        VisualizerStyle.WAVE -> KEY_WAVE_COLOR
        VisualizerStyle.GLOW -> KEY_GLOW_COLOR
        VisualizerStyle.DOT_MATRIX -> KEY_DOT_COLOR
    }

    private fun backgroundKey(style: VisualizerStyle): String = when (style) {
        VisualizerStyle.WAVE -> KEY_WAVE_BACKGROUND
        VisualizerStyle.GLOW -> KEY_GLOW_BACKGROUND
        VisualizerStyle.DOT_MATRIX -> KEY_DOT_BACKGROUND
    }

    /** The panels look best with a solid colour, so ignore any alpha the user typed. */
    private fun opaque(color: Int): Int = color or 0xFF000000.toInt()
}
