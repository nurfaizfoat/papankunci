package com.nurfaizfoat.papankunci

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.customview.widget.ExploreByTouchHelper
import org.xmlpull.v1.XmlPullParser
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A small, dependency-free keyboard in the Gboard tradition.
 *
 * Four QWERTY rows, a ?123 page, and a slim voice bar above the keys. The
 * microphone is the only loaded element: it breathes with the voice level
 * while listening. Everything else stays quiet so typing feels familiar.
 */
class KeyboardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    enum class KeyType { LETTER, SPACE, DEL, SHIFT, ENTER, PAGE, TAB, SPACER, MIC }

    /** What the AI strip above the keys is showing. */
    enum class AiState { IDLE, POLISHING, SUGGESTION }

    /** The three pages a PAGE key can switch to. */
    enum class Page { LETTERS, SYMBOLS, EMOJI }

    data class Key(
        val type: KeyType,
        val label: String,
        val icon: Int,
        val weight: Float,
        val isSpecial: Boolean,
        /** Target page, set on PAGE keys. */
        val page: Page? = null,
        /** Target emoji category id, set on TAB keys. */
        val category: String? = null,
        /** Extra characters offered by a long press, e.g. "_" on the minus key. */
        val alternates: List<String> = emptyList(),
    )

    /** One tab of the emoji page: an id, the tab's glyph and its emoji. */
    data class EmojiCategory(val id: String, val label: String, val emoji: List<String>)

    interface Listener {
        /** Fired on release for every key that is not a page switch. */
        fun onKey(key: Key)

        /** Fired when a key goes down; the microphone uses it to start capture. */
        fun onKeyDown(key: Key) {}

        /** Fired when a held key is released or the gesture is cancelled. */
        fun onKeyUp(key: Key) {}

        /** Fired when a key has been held past the long-press threshold. */
        fun onKeyLongPress(key: Key) {}

        /** Accessibility click: toggles dictation without needing a hold. */
        fun onMicClick() {}

        /** Cancel was tapped while a polish request was running. */
        fun onAiCancel() {}

        /** Apply was tapped on a polished suggestion. */
        fun onAiApply() {}

        /** The polished suggestion was dismissed. */
        fun onAiDismiss() {}
    }

    var listener: Listener? = null

    /** One-shot shift: the next letter is uppercase, then the state clears. */
    var shift = false
        set(value) {
            field = value
            if (::accessibilityHelper.isInitialized) accessibilityHelper.invalidateRoot()
            invalidate()
        }

    /** Sticky caps lock: letters stay uppercase until Shift is tapped again. */
    var capsLock = false
        set(value) {
            field = value
            if (::accessibilityHelper.isInitialized) accessibilityHelper.invalidateRoot()
            invalidate()
        }

    /** True while the microphone is capturing, which turns the voice bar red. */
    var recording = false
        set(value) {
            field = value
            if (!value) {
                inputLevel = 0f
                // Let the ribbons sink back into the line instead of snapping.
                if (visualizerStyle == VisualizerStyle.WAVE &&
                    waveLevels.any { it > 0.01f }
                ) {
                    waveSettling = true
                    waveSettleProgress = 0f
                }
            } else {
                waveSettling = false
                waveSettleProgress = 0f
            }
            if (value) {
                glowSweepTime = 0f
                glowPresence = 0f
                glowPulsePhase = 0f
            }
            if (::accessibilityHelper.isInitialized) accessibilityHelper.invalidateRoot()
            if (isAttachedToWindow) {
                announceForAccessibility(
                    context.getString(if (value) R.string.listening else R.string.stopped),
                )
            }
            invalidate()
        }

    /** 0..1 loudness of the current utterance, used by the voice bar. */
    var inputLevel = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    /** Whether the mic starts on press (push-to-talk) or on release (tap to talk). */
    var holdToTalk = true
        set(value) {
            field = value
            invalidate()
        }

    /** What Enter will do in the focused field, so the key can say so. */
    var editorAction: EditorAction = EditorAction.RETURN
        set(value) {
            field = value
            if (::accessibilityHelper.isInitialized) accessibilityHelper.invalidateRoot()
            invalidate()
        }

    /** What the AI strip is showing: idle, a running polish, or its suggestion. */
    var aiState = AiState.IDLE
        set(value) {
            if (value == field) return
            if (ValueAnimator.areAnimatorsEnabled() && width > 0 && height > 0) {
                prevAiState = field
                prevMatrixKeyRect.set(matrixKeyRect)
                prevTalkButtonRect.set(talkButtonRect)
                prevSuggestionRect.set(suggestionRect)
                prevApplyButtonRect.set(applyButtonRect)
                prevDismissButtonRect.set(dismissButtonRect)
                aiTransitionStartTime = SystemClock.uptimeMillis()
            } else {
                prevAiState = value
                aiTransitionStartTime = 0L
            }
            field = value
            if (value == AiState.POLISHING) {
                aiPolishStartTime = SystemClock.uptimeMillis()
            } else if (prevAiState != AiState.POLISHING) {
                aiPolishStartTime = 0L
            }
            relayout()
            if (::accessibilityHelper.isInitialized) accessibilityHelper.invalidateRoot()
            if (isAttachedToWindow && value == AiState.POLISHING) {
                announceForAccessibility(context.getString(R.string.ai_polishing))
            }
            invalidate()
        }

    /** The polished sentence shown in the suggestion card. */
    var aiSuggestion = ""
        set(value) {
            field = value
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private val radius = 8f * density
    private val gap = 3f * density
    private val padding = 3f * density
    private val minRowHeight = 48f * density
    private val iconHalf = 0.42f
    private val spaceRailMax = 18f * density

    private val keyBg = context.getColor(R.color.key_bg)
    private val specialBg = context.getColor(R.color.key_special_bg)
    private val activeBg = context.getColor(R.color.key_active_bg)
    private val pressedBg = context.getColor(R.color.key_pressed)
    private val pressedBorder = context.getColor(R.color.key_pressed_border)
    private val labelColor = context.getColor(R.color.key_text)
    private val mutedColor = context.getColor(R.color.key_text_muted)
    private val accentColor = context.getColor(R.color.accent)
    private val accentPressed = context.getColor(R.color.brand_pressed)
    private val recordingColor = context.getColor(R.color.recording)
    private val matrixBg = context.getColor(R.color.matrix_bg)
    private val matrixBorder = context.getColor(R.color.matrix_border)
    private val onAccentColor = context.getColor(R.color.on_brand)
    private val borderColor = context.getColor(R.color.key_border)
    private val specialBorderColor = context.getColor(R.color.key_special_border)
    private val backgroundColor = context.getColor(R.color.keyboard_bg)
    private val toolbarBg = context.getColor(R.color.toolbar_bg)

    /** Which animation the voice display draws while dictating. */
    var visualizerStyle = VisualizerStyle.DOT_MATRIX
        set(value) {
            field = value
            if (value != VisualizerStyle.WAVE) waveSettling = false
            if (value != VisualizerStyle.GLOW) {
                glowLevel = 0f
                glowLastFrameTime = 0L
            }
            invalidate()
        }

    /** Active colour of the current visualizer: the dots or the wave line. */
    var visualizerColor = recordingColor
        set(value) {
            field = value
            invalidate()
        }

    /** Panel behind the visualizer, also used to derive its idle border. */
    var visualizerBackground = matrixBg
        set(value) {
            field = value
            invalidate()
        }

    /**
     * The colours the glow blends around the border, in order. Empty means the
     * beam derives its palette from [visualizerColor].
     */
    var visualizerPalette: IntArray = IntArray(0)
        set(value) {
            field = value
            invalidate()
        }

    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
    }
    private val toolbarPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val waveFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val wavePath = Path()
    private var waveLastFrameTime = 0L
    private var waveSettling = false
    private var waveSettleProgress = 0f
    private var waveColorsBase = Int.MIN_VALUE
    private var waveShadersBase = Int.MIN_VALUE
    private var waveShadersLeft = 0f
    private var waveShadersRight = 0f
    private var waveShadersCenterY = 0f

    private data class WaveLayer(
        val hue: Float,
        val gain: Float,
        val speed: Float,
        val amplitudeScale: Float,
        val attack: Float,
        val alpha: Int,
        val phaseOffset: Float,
    )

    /**
     * Three similar ribbons stacked on the same centre line. The chosen wave
     * colour stays on top, with green and red ribbons behind it. Each has its
     * own response to the microphone, so they reach different heights and
     * travel at different speeds.
     *
     * A NaN hue means "keep the chosen colour's hue".
     */
    private val waveLayers = arrayOf(
        WaveLayer(Float.NaN, 1.6f, 1.00f, 1.00f, 5.0f, 170, 0.0f),
        WaveLayer(125f, 1.1f, 0.66f, 0.80f, 3.2f, 125, 1.1f),
        WaveLayer(2f, 2.2f, 1.42f, 0.60f, 7.2f, 115, 2.3f),
    )
    private val waveColors = IntArray(waveLayers.size)
    private val waveShaderCache = arrayOfNulls<LinearGradient>(waveLayers.size)
    private val waveLevels = FloatArray(waveLayers.size)
    private val wavePhases = FloatArray(waveLayers.size)

    private data class WaveComponent(
        val cycles: Float,
        val speed: Float,
        val offset: Float,
        val weight: Float,
    )

    /** Four slow, detuned sines make the soft Siri-like silhouette. */
    private val waveComponents = arrayOf(
        WaveComponent(cycles = 0.95f, speed = 0.55f, offset = 0.00f, weight = 0.90f),
        WaveComponent(cycles = 1.60f, speed = 0.90f, offset = 1.70f, weight = 0.85f),
        WaveComponent(cycles = 2.40f, speed = 0.62f, offset = 3.10f, weight = 0.60f),
        WaveComponent(cycles = 3.30f, speed = 1.05f, offset = 4.20f, weight = 0.35f),
    )
    private val pageDotPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    // Glow border: a beam whose depth and brightness ride the mic level.
    private val glowBandPath = Path()
    private val glowClipPath = Path()
    private val glowBandRect = RectF()
    // The beam sits a hair inside the panel so its blur is not sliced in half
    // by the clip and no hard outline appears at the panel's own edge.
    private val glowBandInset = 1.6f * density
    private var glowLevel = 0f
    private var glowLastFrameTime = 0L
    private var glowPresence = 0f
    private var glowSweepTime = 0f
    private var glowPulsePhase = 0f

    // The Talkify-style beam: a palette stroke masked by a soft blob around a
    // point that sweeps the silhouette.
    private val beamStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val beamMaskPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val beamBlurOuter = BlurMaskFilter(8.0f * density, BlurMaskFilter.Blur.NORMAL)
    private val beamBlurInner = BlurMaskFilter(1.6f * density, BlurMaskFilter.Blur.NORMAL)
    // A very wide blur washes light deep into the panel so the beam has no
    // visible inner edge.
    private val beamBlurWide = BlurMaskFilter(16f * density, BlurMaskFilter.Blur.NORMAL)
    private val beamMaskColors = intArrayOf(
        0xFFFFFFFF.toInt(), 0xF2FFFFFF.toInt(), 0xC8FFFFFF.toInt(),
        0x78FFFFFF, 0x24FFFFFF, 0x00FFFFFF,
    )
    private val beamMaskStops = floatArrayOf(0f, 0.15f, 0.40f, 0.68f, 0.88f, 1f)
    // The crest is a much sharper falloff than the halo, so the travelling
    // light has a hot centre instead of an even smear.
    private val beamCrestMaskColors = intArrayOf(
        0xFFFFFFFF.toInt(), 0xE6FFFFFF.toInt(), 0x80FFFFFF.toInt(),
        0x1FFFFFFF, 0x00FFFFFF,
    )
    private val beamCrestMaskStops = floatArrayOf(0f, 0.22f, 0.50f, 0.80f, 1f)
    private var glowSamples: Array<FloatArray>? = null
    private var glowSampleWidth = 0f
    private var glowSampleHeight = 0f
    private var glowSampleLeft = 0f
    private var glowSampleTop = 0f

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val swipeDistance = 44f * density
    private val matrixCapacities = intArrayOf(
        1, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 6, 6, 6, 5, 5, 4, 4, 3, 3, 2, 2, 1, 1, 1,
    )
    private val previewPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val previewBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
        color = borderColor
    }
    private val spacePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    /** A TextPaint copy for TextUtils.ellipsize, which refuses a plain Paint. */
    private val ellipsisPaint = TextPaint()

    private var aiPolishStartTime = 0L
    private var prevAiState = AiState.IDLE
    private var aiTransitionStartTime = 0L
    private val prevMatrixKeyRect = RectF()
    private val prevTalkButtonRect = RectF()
    private val prevSuggestionRect = RectF()
    private val prevApplyButtonRect = RectF()
    private val prevDismissButtonRect = RectF()
    private val aiShimmerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val aiShimmerMatrix = Matrix()
    private var aiShimmerShader: LinearGradient? = null
    private var aiShimmerBandWidth = 0f
    private val aiHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var aiHaloShader: RadialGradient? = null
    private var aiHaloRadius = 0f

    private val icons = mutableMapOf<Int, Drawable?>()
    private val handler = Handler(Looper.getMainLooper())

    private var letterRows: List<List<Key>> = emptyList()
    private var symbolRows: List<List<Key>> = emptyList()
    private var emojiRows: List<List<Key>> = emptyList()
    private var page = Page.LETTERS

    /** Emoji categories in tab order. The first one is always the recents tab. */
    private var emojiCategories: List<EmojiCategory> = emptyList()
    private var emojiCategory = EmojiStore.RECENTS
    private var emojiPage = 0
    private var emojiPageCount = 1
    private var emojiItems: List<String> = emptyList()
    private val emojiGridArea = RectF()
    private val dotsRect = RectF()

    private val rows: List<List<Key>>
        get() = when (page) {
            Page.LETTERS -> letterRows
            Page.SYMBOLS -> symbolRows
            Page.EMOJI -> emojiRows
        }

    private var keyRects: List<Pair<RectF, Key>> = emptyList()

    /** A finger on the keyboard. Tracking them per pointer lets fast, overlapping taps all land. */
    private class PointerPress(
        val key: Key?,
        val rect: RectF?,
        var originX: Float,
        val originY: Float,
        var longPressed: Boolean = false,
        var dragged: Boolean = false,
        var acted: Boolean = false,
        /** True once this press has flipped an emoji page, so the lift types nothing. */
        var paged: Boolean = false,
        /** Pending long-press that opens this key's alternate-character popup. */
        var altRunnable: Runnable? = null,
    )

    /** A row of alternate characters shown above a key that is being held. */
    private class AltPopup(
        val pointerId: Int,
        val key: Key,
        val keyRect: RectF,
        var selected: Int = 0,
    )

    private val presses = HashMap<Int, PointerPress>()
    private var previewPointer = -1
    private var previewKey: Key? = null
    private var previewRect: RectF? = null
    private var altPopup: AltPopup? = null

    /** The voice bar stays held even if the finger slides off it. */
    private var holdingMic = false
    private var micPointer = -1
    private var repeatKey: Key? = null

    private var toolbarHeight = 0f
    private val matrixKeyRect = RectF()
    private val talkButtonRect = RectF()
    private val talkButtonHitRect = RectF()
    private val suggestionRect = RectF()
    private val applyButtonRect = RectF()
    private val applyButtonHitRect = RectF()
    private val dismissButtonRect = RectF()
    private val dismissButtonHitRect = RectF()

    private val deleteRepeat = object : Runnable {
        override fun run() {
            val key = repeatKey ?: return
            listener?.onKey(key)
            handler.postDelayed(this, DELETE_REPEAT_MS)
        }
    }

    /** Holding Enter types a line break; a tap still performs the editor action. */
    private val enterLongPress = object : Runnable {
        override fun run() {
            val press = presses.values.firstOrNull { it.key?.type == KeyType.ENTER } ?: return
            press.longPressed = true
            clearPreview()
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            listener?.onKeyLongPress(press.key!!)
            invalidate()
        }
    }

    /** Holding Shift turns on caps lock; a tap still toggles one-shot shift. */
    private val shiftLongPress = object : Runnable {
        override fun run() {
            val press = presses.values.firstOrNull { it.key?.type == KeyType.SHIFT } ?: return
            press.longPressed = true
            clearPreview()
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            listener?.onKeyLongPress(press.key!!)
            invalidate()
        }
    }

    private lateinit var accessibilityHelper: ExploreByTouchHelper

    init {
        letterRows = loadLayout(R.xml.keyboard_layout)
        symbolRows = loadLayout(R.xml.keyboard_symbols)
        emojiCategories = loadEmojiCatalog()
        rebuildEmojiPage()
        accessibilityHelper = object : ExploreByTouchHelper(this) {
            override fun getVirtualViewAt(x: Float, y: Float): Int {
                if (applyButtonHitRect.contains(x, y)) return APPLY_ID
                if (dismissButtonHitRect.contains(x, y)) return DISMISS_ID
                if (talkButtonHitRect.contains(x, y)) return MIC_ID
                val index = keyRects.indexOfFirst { (rect, key) ->
                    key.type != KeyType.SPACER && rect.contains(x, y)
                }
                return if (index >= 0) index else ExploreByTouchHelper.INVALID_ID
            }

            override fun getVisibleVirtualViews(virtualViewIds: MutableList<Int>) {
                keyRects.forEachIndexed { index, (_, key) ->
                    if (key.type != KeyType.SPACER) virtualViewIds.add(index)
                }
                if (!applyButtonRect.isEmpty) virtualViewIds.add(APPLY_ID)
                if (!dismissButtonRect.isEmpty) virtualViewIds.add(DISMISS_ID)
                if (!talkButtonRect.isEmpty) virtualViewIds.add(MIC_ID)
            }

            override fun onPopulateNodeForVirtualView(
                virtualViewId: Int,
                node: AccessibilityNodeInfoCompat,
            ) {
                node.className = "android.widget.Button"
                node.isEnabled = true
                node.isFocusable = true
                node.isClickable = true
                node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK)

                if (virtualViewId == MIC_ID) {
                    node.contentDescription = context.getString(
                        when {
                            aiState == AiState.POLISHING -> R.string.ai_cancel
                            recording -> R.string.mic_stop
                            else -> R.string.mic_start
                        },
                    )
                    node.setBoundsInParent(Rect().also { talkButtonHitRect.round(it) })
                    return
                }
                if (virtualViewId == APPLY_ID) {
                    node.contentDescription = context.getString(R.string.ai_apply)
                    node.setBoundsInParent(Rect().also { applyButtonHitRect.round(it) })
                    return
                }
                if (virtualViewId == DISMISS_ID) {
                    node.contentDescription = context.getString(R.string.ai_dismiss_action)
                    node.setBoundsInParent(Rect().also { dismissButtonHitRect.round(it) })
                    return
                }

                val entry = keyRects.getOrNull(virtualViewId) ?: return
                val key = entry.second
                node.contentDescription = keyDescription(key)
                // TalkBack cannot hold and slide, so expose each hidden symbol
                // as its own action in the node's local context menu.
                key.alternates.forEachIndexed { index, alternate ->
                    node.addAction(
                        AccessibilityNodeInfoCompat.AccessibilityActionCompat(
                            ALT_ACTION_BASE + index,
                            context.getString(R.string.a11y_type_symbol, alternate),
                        ),
                    )
                }
                if (key.type == KeyType.SHIFT) {
                    node.isCheckable = true
                    node.isChecked = shift || capsLock
                }
                if (key.type == KeyType.TAB) {
                    node.isCheckable = true
                    node.isChecked = key.category == emojiCategory
                }
                node.setBoundsInParent(Rect().also { entry.first.round(it) })
            }

            override fun onPerformActionForVirtualView(
                virtualViewId: Int,
                action: Int,
                arguments: Bundle?,
            ): Boolean {
                if (action in ALT_ACTION_BASE until ALT_ACTION_BASE + ALT_ACTION_LIMIT) {
                    val key = keyRects.getOrNull(virtualViewId)?.second ?: return false
                    val alternate = key.alternates.getOrNull(action - ALT_ACTION_BASE)
                        ?: return false
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    listener?.onKey(key.copy(label = alternate, alternates = emptyList()))
                    return true
                }
                if (action != AccessibilityNodeInfoCompat.ACTION_CLICK) return false
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)

                when (virtualViewId) {
                    APPLY_ID -> {
                        listener?.onAiApply()
                        accessibilityHelper.invalidateRoot()
                        return true
                    }
                    DISMISS_ID -> {
                        listener?.onAiDismiss()
                        accessibilityHelper.invalidateRoot()
                        return true
                    }
                }
                if (virtualViewId == MIC_ID) {
                    if (aiState == AiState.POLISHING) listener?.onAiCancel() else listener?.onMicClick()
                    accessibilityHelper.invalidateRoot()
                    return true
                }

                val key = keyRects.getOrNull(virtualViewId)?.second ?: return false
                when (key.type) {
                    KeyType.PAGE -> showPage(key.page ?: Page.LETTERS)
                    KeyType.TAB -> showCategory(key.category ?: EmojiStore.RECENTS)
                    else -> {
                        listener?.onKey(key)
                        if (isEmojiKey(key)) recordEmoji(key.label)
                    }
                }
                accessibilityHelper.invalidateRoot()
                return true
            }
        }
        ViewCompat.setAccessibilityDelegate(this, accessibilityHelper)
    }

    private fun loadLayout(resId: Int): List<List<Key>> {
        val parser = resources.getXml(resId)
        val parsed = mutableListOf<List<Key>>()
        var current: MutableList<Key>? = null
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "row" -> current = mutableListOf()
                    "key" -> current?.add(parseKey(parser))
                }
                XmlPullParser.END_TAG -> when (parser.name) {
                    "row" -> {
                        current?.let { if (it.isNotEmpty()) parsed += it }
                        current = null
                    }
                }
            }
            event = parser.next()
        }
        return parsed
    }

    private fun parseKey(parser: XmlPullParser): Key {
        val typeName = parser.getAttributeValue(null, "type") ?: "letter"
        val type = runCatching { KeyType.valueOf(typeName.uppercase()) }.getOrDefault(KeyType.LETTER)
        val label = parser.getAttributeValue(null, "label") ?: ""
        val iconName = parser.getAttributeValue(null, "icon")
        val weight = parser.getAttributeValue(null, "width")?.toFloatOrNull() ?: 1f
        val pageName = parser.getAttributeValue(null, "page")
        val targetPage = pageName?.let { name ->
            runCatching { Page.valueOf(name.uppercase()) }.getOrNull()
        }
        val icon = when (iconName) {
            "shift" -> R.drawable.ic_shift
            "backspace" -> R.drawable.ic_backspace
            "enter" -> R.drawable.ic_enter
            else -> 0
        }
        val alternates = parser.getAttributeValue(null, "alternates")
            ?.split(' ', '\t', '\n')
            ?.filter { it.isNotEmpty() }
            .orEmpty()
        return Key(
            type,
            label,
            icon,
            weight,
            type != KeyType.LETTER && type != KeyType.SPACER,
            targetPage,
            alternates = alternates,
        )
    }

    private fun iconFor(resId: Int): Drawable? = icons.getOrPut(resId) {
        context.getDrawable(resId)?.mutate()
    }

    /** Reads the tab order and every category's emoji, keeping the file order. */
    private fun loadEmojiCatalog(): List<EmojiCategory> {
        val parser = resources.getXml(R.xml.emoji_catalog)
        val categories = mutableListOf<EmojiCategory>()
        var id: String? = null
        var label = ""
        var emoji = mutableListOf<String>()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "category" -> {
                        id = parser.getAttributeValue(null, "id")
                        label = parser.getAttributeValue(null, "label") ?: ""
                        emoji = mutableListOf()
                    }
                    "emoji" -> parser.nextText().trim().let { if (it.isNotEmpty()) emoji += it }
                }
                XmlPullParser.END_TAG -> if (parser.name == "category") {
                    id?.let { categories += EmojiCategory(it, label, emoji) }
                    id = null
                }
            }
            event = parser.next()
        }
        return categories
    }

    /**
     * Builds the emoji page: a fixed [EMOJI_GRID_ROWS] of ten key slots (padded
     * with spacers so every page has the same geometry), the category tabs, and
     * the function row. Rebuilt on page/category changes and recents updates.
     */
    private fun rebuildEmojiPage() {
        emojiItems = if (emojiCategory == EmojiStore.RECENTS) {
            EmojiStore.recent(context)
        } else {
            emojiCategories.firstOrNull { it.id == emojiCategory }?.emoji.orEmpty()
        }
        emojiPageCount = ((emojiItems.size + EMOJI_PER_PAGE - 1) / EMOJI_PER_PAGE)
            .coerceAtLeast(1)
        emojiPage = emojiPage.coerceIn(0, emojiPageCount - 1)

        val start = emojiPage * EMOJI_PER_PAGE
        val visible = emojiItems.subList(start, minOf(start + EMOJI_PER_PAGE, emojiItems.size))
        val grid = ArrayList<List<Key>>(EMOJI_GRID_ROWS)
        for (row in 0 until EMOJI_GRID_ROWS) {
            val from = row * EMOJI_COLUMNS
            val rowItems = if (from < visible.size) {
                visible.subList(from, minOf(from + EMOJI_COLUMNS, visible.size))
            } else {
                emptyList()
            }
            grid += rowItems.map { Key(KeyType.LETTER, it, 0, 1f, false) } +
                List(EMOJI_COLUMNS - rowItems.size) { SPACER_KEY }
        }
        val pageRows = grid.toMutableList()
        pageRows += tabRow()
        pageRows += functionRow()
        emojiRows = pageRows
    }

    /** The category strip: one tab per catalog category, recents first. */
    private fun tabRow(): List<Key> = emojiCategories.map { category ->
        Key(KeyType.TAB, category.label, 0, 1f, true, category = category.id)
    }

    /** ABC, delete, punctuation, space and enter, mirroring the letter page. */
    private fun functionRow(): List<Key> = listOf(
        Key(KeyType.PAGE, "ABC", 0, 1.4f, true, page = Page.LETTERS),
        Key(KeyType.DEL, "", R.drawable.ic_backspace, 1.4f, true),
        Key(KeyType.LETTER, ",", 0, 0.9f, false),
        Key(KeyType.SPACE, "", 0, 2.6f, true),
        Key(KeyType.LETTER, ".", 0, 0.9f, false),
        Key(KeyType.ENTER, "", R.drawable.ic_enter, 1.4f, true),
    )

    private fun showCategory(id: String) {
        if (emojiCategory == id) return
        emojiCategory = id
        emojiPage = 0
        refreshEmojiPage()
    }

    /** Swipes one page forward or back inside a category. */
    private fun turnEmojiPage(delta: Int): Boolean {
        val target = emojiPage + delta
        if (target !in 0 until emojiPageCount) return false
        emojiPage = target
        refreshEmojiPage()
        return true
    }

    private fun refreshEmojiPage() {
        rebuildEmojiPage()
        layoutKeys(width, height)
        if (::accessibilityHelper.isInitialized) accessibilityHelper.invalidateRoot()
        invalidate()
    }

    /** Records an emoji as recently used, which also updates the open recents tab. */
    private fun recordEmoji(emoji: String) {
        EmojiStore.record(context, emoji)
        if (emojiCategory == EmojiStore.RECENTS) refreshEmojiPage()
    }

    private fun isEmojiKey(key: Key): Boolean =
        key.type == KeyType.LETTER && isEmojiLabel(key.label)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val desired = (minRowHeight * rows.size).roundToInt() +
            (2 * padding).roundToInt() +
            (48f * density).roundToInt()
        val heightMode = MeasureSpec.getMode(heightMeasureSpec)
        val available = MeasureSpec.getSize(heightMeasureSpec)
        val height = if (heightMode != MeasureSpec.UNSPECIFIED && available in 1 until desired) {
            available
        } else {
            desired
        }
        setMeasuredDimension(width, height)
        layoutKeys(width, height)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        layoutKeys(w, h)
    }

    private fun layoutKeys(width: Int, height: Int) {
        if (rows.isEmpty() || width <= 0 || height <= 0) {
            keyRects = emptyList()
            return
        }

        // The bar scales with the keyboard, so the settings preview keeps the
        // same proportions instead of showing a full-size toolbar over toy keys.
        toolbarHeight = height * 0.19f
        hintPaint.textSize = toolbarHeight * 0.30f
        val voiceInsetY = toolbarHeight * 0.13f
        val voiceKeyHeight = toolbarHeight - 2f * voiceInsetY
        val rowTop = toolbarHeight + padding + gap / 2f
        val voiceGapY = ((rowTop - voiceKeyHeight) / 2f).coerceAtLeast(padding)
        val barTop = voiceGapY
        val barBottom = rowTop - voiceGapY
        val barLeft = padding
        val barRight = width - padding
        val voiceGap = 8f * density
        val smallGap = 4f * density
        val hitTop = 0f
        val hitBottom = maxOf(toolbarHeight, 48f * density)
        matrixKeyRect.set(barLeft, barTop, barRight, barBottom)
        talkButtonRect.setEmpty()
        suggestionRect.setEmpty()
        applyButtonRect.setEmpty()
        dismissButtonRect.setEmpty()
        when (aiState) {
            // The suggestion takes the strip: card on the left, then Apply and ×.
            AiState.SUGGESTION -> {
                val dismissWidth = (barBottom - barTop).coerceAtMost((barRight - barLeft) / 4f)
                val applyWidth = hintPaint.measureText(context.getString(R.string.ai_apply)) +
                    32f * density
                dismissButtonRect.set(barRight - dismissWidth, barTop, barRight, barBottom)
                applyButtonRect.set(
                    dismissButtonRect.left - smallGap - applyWidth, barTop,
                    dismissButtonRect.left - smallGap, barBottom,
                )
                suggestionRect.set(barLeft, barTop, applyButtonRect.left - smallGap, barBottom)
            }
            // Polishing and Idle share the same right-hand button width so the
            // split never jumps when transitioning between them.
            AiState.POLISHING, AiState.IDLE -> {
                val idleWidth = hintPaint.measureText(
                    context.getString(
                        if (holdToTalk) R.string.keyboard_hint_hold else R.string.keyboard_hint_tap,
                    ),
                )
                val listeningWidth = hintPaint.measureText(
                    context.getString(R.string.keyboard_hint_listening),
                )
                val cancelWidth = hintPaint.measureText(
                    context.getString(R.string.ai_cancel),
                )
                val buttonWidth = maxOf(idleWidth, listeningWidth, cancelWidth) + 32f * density
                val buttonLeft = (barRight - buttonWidth).coerceAtLeast(barLeft + 1f)
                talkButtonRect.set(buttonLeft, barTop, barRight, barBottom)
                matrixKeyRect.set(
                    barLeft, barTop,
                    (buttonLeft - voiceGap).coerceAtLeast(barLeft + 1f), barBottom,
                )
            }
        }
        talkButtonHitRect.set(talkButtonRect.left, hitTop, talkButtonRect.right, hitBottom)
        applyButtonHitRect.set(applyButtonRect.left, hitTop, applyButtonRect.right, hitBottom)
        dismissButtonHitRect.set(dismissButtonRect.left, hitTop, dismissButtonRect.right, hitBottom)

        val contentTop = toolbarHeight + padding
        val showDots = page == Page.EMOJI && emojiPageCount > 1
        val dotsHeight = if (showDots) DOTS_HEIGHT * density else 0f
        val contentHeight = height - contentTop - padding - dotsHeight
        if (contentHeight <= 0) {
            keyRects = emptyList()
            return
        }
        val rowHeight = contentHeight / rows.size
        if (showDots) {
            dotsRect.set(padding, contentTop + contentHeight, width - padding, height - padding)
        } else {
            dotsRect.setEmpty()
        }
        if (page == Page.EMOJI) {
            emojiGridArea.set(
                padding,
                contentTop,
                width - padding,
                contentTop + rowHeight * EMOJI_GRID_ROWS,
            )
        } else {
            emojiGridArea.setEmpty()
        }
        val laid = mutableListOf<Pair<RectF, Key>>()
        rows.forEachIndexed { rowIndex, row ->
            val totalWeight = row.sumOf { it.weight.toDouble() }.toFloat()
            val usable = width - (2 * padding) - (gap * (row.size - 1))
            var x = padding
            val top = contentTop + rowIndex * rowHeight
            val bottom = top + rowHeight - gap
            row.forEach { key ->
                val keyWidth = usable * key.weight / totalWeight
                laid += RectF(x, top + gap / 2, x + keyWidth, bottom) to key
                x += keyWidth + gap
            }
        }
        keyRects = laid
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(backgroundColor)
        drawToolbar(canvas)

        val text = textFor()
        val highlighted = presses.values.mapNotNullTo(mutableSetOf()) { it.key }
        for ((rect, key) in keyRects) {
            drawKey(canvas, rect, key, key in highlighted, text)
        }
        previewKey?.let { key -> previewRect?.let { rect -> drawPreview(canvas, rect, key) } }
        drawAltPopup(canvas)

        if (page == Page.EMOJI) {
            if (emojiItems.isEmpty()) drawEmojiEmpty(canvas)
            if (!dotsRect.isEmpty) drawPageDots(canvas)
        }

        if ((recording || waveSettling ||
                aiState == AiState.POLISHING ||
                aiTransitionStartTime != 0L ||
                (visualizerStyle == VisualizerStyle.GLOW && glowPresence > 0.01f)) &&
            ValueAnimator.areAnimatorsEnabled()
        ) {
            postInvalidateOnAnimation()
        }
    }

    /** "No recent emoji yet" in the middle of the grid, before anything is used. */
    private fun drawEmojiEmpty(canvas: Canvas) {
        labelPaint.textSize = 13f * density
        labelPaint.color = mutedColor
        val baseline = emojiGridArea.centerY() -
            (labelPaint.descent() + labelPaint.ascent()) / 2f
        canvas.drawText(
            context.getString(R.string.emoji_recents_empty),
            emojiGridArea.centerX(),
            baseline,
            labelPaint,
        )
    }

    /** Page position inside a category; only drawn when the category has pages. */
    private fun drawPageDots(canvas: Canvas) {
        val dotSize = 3.5f * density
        val spacing = 5f * density
        val total = emojiPageCount * dotSize + (emojiPageCount - 1) * spacing
        var x = dotsRect.centerX() - total / 2f
        val centerY = dotsRect.centerY()
        for (index in 0 until emojiPageCount) {
            pageDotPaint.color = if (index == emojiPage) accentColor else matrixBorder
            canvas.drawCircle(x + dotSize / 2f, centerY, dotSize / 2f, pageDotPaint)
            x += dotSize + spacing
        }
    }

    /** Letter labels depend on the shift state, so they are computed once. */
    private fun textFor(): (Key) -> String = { key ->
        when (key.type) {
            KeyType.LETTER -> if (shift || capsLock) key.label.uppercase() else key.label
            else -> key.label
        }
    }

    private fun drawToolbar(canvas: Canvas) {
        if (aiTransitionStartTime != 0L && prevAiState != aiState && ValueAnimator.areAnimatorsEnabled()) {
            val raw = ((SystemClock.uptimeMillis() - aiTransitionStartTime) / AI_TRANSITION_MS.toFloat())
                .coerceIn(0f, 1f)
            if (raw < 1f) {
                // Cubic ease-in-out crossfade bounded strictly to the toolbar strip.
                val eased = raw * raw * (3f - 2f * raw)
                val outAlpha = ((1f - eased) * 255f).roundToInt().coerceIn(0, 255)
                val inAlpha = (eased * 255f).roundToInt().coerceIn(0, 255)
                val stripBottom = toolbarHeight + padding
                if (outAlpha > 0) {
                    val outSave = canvas.saveLayerAlpha(0f, 0f, width.toFloat(), stripBottom, outAlpha)
                    drawToolbarState(
                        canvas, prevAiState,
                        prevMatrixKeyRect, prevTalkButtonRect,
                        prevSuggestionRect, prevApplyButtonRect, prevDismissButtonRect,
                    )
                    canvas.restoreToCount(outSave)
                }
                if (inAlpha > 0) {
                    val inSave = canvas.saveLayerAlpha(0f, 0f, width.toFloat(), stripBottom, inAlpha)
                    drawToolbarState(
                        canvas, aiState,
                        matrixKeyRect, talkButtonRect,
                        suggestionRect, applyButtonRect, dismissButtonRect,
                    )
                    canvas.restoreToCount(inSave)
                }
                return
            }
            aiTransitionStartTime = 0L
            prevAiState = aiState
            if (aiState != AiState.POLISHING) aiPolishStartTime = 0L
        }
        drawToolbarState(
            canvas, aiState,
            matrixKeyRect, talkButtonRect,
            suggestionRect, applyButtonRect, dismissButtonRect,
        )
    }

    private fun drawToolbarState(
        canvas: Canvas,
        state: AiState,
        barRect: RectF,
        buttonRect: RectF,
        cardRect: RectF,
        applyRect: RectF,
        dismissRect: RectF,
    ) {
        when (state) {
            AiState.SUGGESTION -> drawAiSuggestion(canvas, cardRect, applyRect, dismissRect)
            AiState.POLISHING -> drawAiPolishing(canvas, barRect, buttonRect)
            AiState.IDLE -> drawIdleToolbar(canvas, barRect, buttonRect)
        }
    }

    private fun drawIdleToolbar(canvas: Canvas, barRect: RectF, buttonRect: RectF) {
        // Two keys share the strip: a read-only visualizer on the left and a
        // hug-content talk button on the right.
        val active = holdingMic || recording

        toolbarPaint.color = visualizerBackground
        canvas.drawRoundRect(barRect, radius, radius, toolbarPaint)
        if (visualizerStyle != VisualizerStyle.GLOW) {
            borderPaint.color = if (recording) visualizerColor else visualizerBorder()
            canvas.drawRoundRect(barRect, radius, radius, borderPaint)
        }

        toolbarPaint.color = if (active) activeBg else toolbarBg
        canvas.drawRoundRect(buttonRect, radius, radius, toolbarPaint)
        borderPaint.color = if (active) accentColor else borderColor
        canvas.drawRoundRect(buttonRect, radius, radius, borderPaint)

        val label = context.getString(
            when {
                active -> R.string.keyboard_hint_listening
                holdToTalk -> R.string.keyboard_hint_hold
                else -> R.string.keyboard_hint_tap
            },
        )
        hintPaint.textSize = toolbarHeight * 0.30f
        hintPaint.textAlign = Paint.Align.CENTER
        hintPaint.color = if (active) accentColor else mutedColor
        val baseline = buttonRect.centerY() -
            (hintPaint.descent() + hintPaint.ascent()) / 2f
        canvas.drawText(label, buttonRect.centerX(), baseline, hintPaint)

        when (visualizerStyle) {
            VisualizerStyle.DOT_MATRIX -> drawMatrixKey(canvas, barRect)
            VisualizerStyle.WAVE -> drawWaveKey(canvas, barRect)
            VisualizerStyle.GLOW -> drawGlowKey(canvas, barRect)
        }
    }

    /** A running polish: shimmer sweep, rotating sparkle, and a Cancel key. */
    private fun drawAiPolishing(canvas: Canvas, barRect: RectF, buttonRect: RectF) {
        val animEnabled = ValueAnimator.areAnimatorsEnabled()
        val elapsedSec = if (animEnabled && aiPolishStartTime != 0L) {
            (SystemClock.uptimeMillis() - aiPolishStartTime) / 1000f
        } else {
            0f
        }

        toolbarPaint.color = context.getColor(R.color.ai_bar)
        canvas.drawRoundRect(barRect, radius, radius, toolbarPaint)

        if (animEnabled && barRect.width() > 0f) {
            val bandWidth = maxOf(barRect.width() * 0.55f, 120f * density)
            if (aiShimmerShader == null || aiShimmerBandWidth != bandWidth) {
                aiShimmerBandWidth = bandWidth
                aiShimmerShader = LinearGradient(
                    0f, 0f, bandWidth, barRect.height() * 0.65f,
                    intArrayOf(
                        0x00FFFFFF,
                        context.getColor(R.color.ai_shimmer_core),
                        context.getColor(R.color.ai_shimmer_tail),
                        0x00FFFFFF,
                    ),
                    floatArrayOf(0f, 0.42f, 0.68f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            val phase = (elapsedSec % AI_SHIMMER_PERIOD_SEC) / AI_SHIMMER_PERIOD_SEC
            val travel = barRect.width() + bandWidth * 2f
            aiShimmerMatrix.setTranslate(
                barRect.left - bandWidth + phase * travel,
                barRect.top,
            )
            aiShimmerShader?.let { shader ->
                shader.setLocalMatrix(aiShimmerMatrix)
                aiShimmerPaint.shader = shader
                canvas.drawRoundRect(barRect, radius, radius, aiShimmerPaint)
            }
        }

        borderPaint.color = AI_BAR_BORDER
        canvas.drawRoundRect(barRect, radius, radius, borderPaint)

        toolbarPaint.color = toolbarBg
        canvas.drawRoundRect(buttonRect, radius, radius, toolbarPaint)
        borderPaint.color = borderColor
        canvas.drawRoundRect(buttonRect, radius, radius, borderPaint)

        val paddingX = 11f * density
        val sparkleMark = context.getString(R.string.ai_mark)
        hintPaint.textSize = toolbarHeight * 0.36f
        val sparkleSize = hintPaint.measureText(sparkleMark)
        val sparkleCx = barRect.left + paddingX + sparkleSize / 2f
        val sparkleCy = barRect.centerY()

        val haloRadius = maxOf(sparkleSize * 0.95f, 11f * density)
        if (aiHaloShader == null || aiHaloRadius != haloRadius) {
            aiHaloRadius = haloRadius
            aiHaloShader = RadialGradient(
                0f, 0f, haloRadius,
                intArrayOf(0x88A8C7FA.toInt(), 0x33A8C7FA, 0x00A8C7FA),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
            aiHaloPaint.shader = aiHaloShader
        }
        canvas.save()
        canvas.translate(sparkleCx, sparkleCy)
        canvas.drawCircle(0f, 0f, haloRadius, aiHaloPaint)
        if (animEnabled) {
            val angle = (elapsedSec * AI_SPARKLE_DEG_PER_SEC) % 360f
            val pulse = 1f + 0.08f * sin(elapsedSec * 2f * PI.toFloat() / 1.2f)
            canvas.rotate(angle)
            canvas.scale(pulse, pulse)
        }
        hintPaint.textAlign = Paint.Align.CENTER
        hintPaint.color = accentColor
        val sparkleBaseline = -(hintPaint.descent() + hintPaint.ascent()) / 2f
        canvas.drawText(sparkleMark, 0f, sparkleBaseline, hintPaint)
        canvas.restore()

        hintPaint.textSize = toolbarHeight * 0.30f
        hintPaint.textAlign = Paint.Align.LEFT
        hintPaint.color = accentColor
        val textLeft = sparkleCx + sparkleSize / 2f + 7f * density
        ellipsisPaint.set(hintPaint)
        val shown = TextUtils.ellipsize(
            context.getString(R.string.ai_polishing_label),
            ellipsisPaint,
            (barRect.right - paddingX - textLeft).coerceAtLeast(1f),
            TextUtils.TruncateAt.END,
        ).toString()
        val baseline = barRect.centerY() -
            (hintPaint.descent() + hintPaint.ascent()) / 2f
        canvas.drawText(shown, textLeft, baseline, hintPaint)

        drawButtonLabel(canvas, buttonRect, context.getString(R.string.ai_cancel), mutedColor)
    }

    /** The polished sentence with Apply and dismiss keys. */
    private fun drawAiSuggestion(
        canvas: Canvas,
        cardRect: RectF,
        applyRect: RectF,
        dismissRect: RectF,
    ) {
        toolbarPaint.color = toolbarBg
        canvas.drawRoundRect(cardRect, radius, radius, toolbarPaint)
        borderPaint.color = borderColor
        canvas.drawRoundRect(cardRect, radius, radius, borderPaint)

        toolbarPaint.color = accentColor
        canvas.drawRoundRect(applyRect, radius, radius, toolbarPaint)

        toolbarPaint.color = context.getColor(R.color.surface_3)
        canvas.drawRoundRect(dismissRect, radius, radius, toolbarPaint)

        hintPaint.textSize = toolbarHeight * 0.28f
        hintPaint.textAlign = Paint.Align.LEFT
        hintPaint.color = labelColor
        val paddingX = 9f * density
        ellipsisPaint.set(hintPaint)
        val shown = TextUtils.ellipsize(
            context.getString(R.string.ai_suggestion, aiSuggestion),
            ellipsisPaint,
            (cardRect.width() - 2f * paddingX).coerceAtLeast(1f),
            TextUtils.TruncateAt.END,
        ).toString()
        val baseline = cardRect.centerY() -
            (hintPaint.descent() + hintPaint.ascent()) / 2f
        canvas.drawText(shown, cardRect.left + paddingX, baseline, hintPaint)

        drawButtonLabel(canvas, applyRect, context.getString(R.string.ai_apply), onAccentColor)

        hintPaint.textSize = toolbarHeight * 0.44f
        hintPaint.textAlign = Paint.Align.CENTER
        hintPaint.color = mutedColor
        val dismissBaseline = dismissRect.centerY() -
            (hintPaint.descent() + hintPaint.ascent()) / 2f
        canvas.drawText(
            context.getString(R.string.ai_dismiss),
            dismissRect.centerX(),
            dismissBaseline,
            hintPaint,
        )
    }

    private fun drawButtonLabel(canvas: Canvas, rect: RectF, label: String, color: Int) {
        hintPaint.textSize = toolbarHeight * 0.30f
        hintPaint.textAlign = Paint.Align.CENTER
        hintPaint.color = color
        val baseline = rect.centerY() - (hintPaint.descent() + hintPaint.ascent()) / 2f
        canvas.drawText(label, rect.centerX(), baseline, hintPaint)
    }

    /** A restrained border that belongs to whatever background colour was chosen. */
    private fun visualizerBorder(): Int = blend(visualizerBackground, visualizerColor, 0.35f)

    private fun blend(base: Int, tint: Int, amount: Float): Int {
        val fraction = amount.coerceIn(0f, 1f)
        fun channel(from: Int, to: Int): Int =
            (from * (1f - fraction) + to * fraction).roundToInt().coerceIn(0, 255)
        return Color.argb(
            Color.alpha(base),
            channel(Color.red(base), Color.red(tint)),
            channel(Color.green(base), Color.green(tint)),
            channel(Color.blue(base), Color.blue(tint)),
        )
    }

    /**
     * An inner shadow that hugs the panel edge and swells with the voice. The
     * band's inner edge is pushed inward by a sum of closed sine waves, so the
     * crests travel around the rounded rectangle while the microphone is open.
     * The whole thing is clipped to the panel, so the glow can never spill onto
     * the keys.
     */
    private fun drawGlowKey(canvas: Canvas, rect: RectF) {
        if (rect.width() <= 0f || rect.height() <= 0f) return

        val now = SystemClock.uptimeMillis()
        val delta = if (glowLastFrameTime == 0L) {
            0f
        } else {
            ((now - glowLastFrameTime) / 1000f).coerceIn(0f, 0.1f)
        }
        glowLastFrameTime = now
        if (recording) {
            // Snappy attack so quiet syllables still light the border, slower release.
            val rate = if (inputLevel > glowLevel) 14f else 5f
            glowLevel += (inputLevel - glowLevel) * (1f - exp(-delta * rate))
        } else {
            glowLevel += (0f - glowLevel) * (1f - exp(-delta * 10f))
        }
        glowLevel = glowLevel.coerceIn(0f, 1f)
        // Lift weak levels, but keep quiet rooms from lighting the full border.
        val response = (glowLevel * 1.5f).coerceAtMost(1f).pow(0.60f)
        glowPulsePhase += delta * (10.5f + 15.0f * response)

        // Talkify ramps the beam in and out over 0.4s and freezes the sweep
        // while the mic is dead.
        val target = if (recording) 1f else 0f
        val step = delta / 0.4f
        glowPresence = if (target > glowPresence) {
            (glowPresence + step).coerceAtMost(1f)
        } else {
            (glowPresence - step).coerceAtLeast(0f)
        }
        if (recording) glowSweepTime += delta

        ensureGlowSamples(rect)
        val samples = glowSamples ?: return
        if (glowPresence > 0.01f) drawGlowBeam(canvas, rect, samples, response)
    }

    /**
     * The Edge Glow beam, following Talkify: a palette stroke blended in soft
     * layers, masked by a blob that travels the silhouette. Only the part of the
     * border near the moving origin is visible, so the light sweeps around
     * instead of ringing the whole panel.
     */
    private fun drawGlowBeam(
        canvas: Canvas,
        rect: RectF,
        samples: Array<FloatArray>,
        response: Float,
    ) {
        if (samples.isEmpty()) return
        val fraction = glowSweepFraction(glowSweepTime)
        val origin = samples[(fraction * samples.size).toInt().coerceIn(0, samples.size - 1)]
        val ox = origin[0]
        val oy = origin[1]

        glowBandRect.set(rect)
        glowBandRect.inset(glowBandInset, glowBandInset)
        val bandRadius = (radius - glowBandInset).coerceAtLeast(1f)
        glowBandPath.reset()
        glowBandPath.addRoundRect(glowBandRect, bandRadius, bandRadius, Path.Direction.CW)
        glowClipPath.reset()
        glowClipPath.addRoundRect(rect, radius, radius, Path.Direction.CW)

        val checkpoint = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
        // The beam lives inside the panel; its blur may soften right up to the
        // edge but never spills onto the keyboard around it.
        canvas.clipPath(glowClipPath)
        val palette = beamPalette()
        beamStrokePaint.shader = SweepGradient(rect.centerX(), rect.centerY(), palette, null)
        // Throb between a bright peak and a still-lit trough; the swing grows
        // with the voice so loud syllables flash instead of only getting wider.
        val throb = 0.5f - 0.5f * sin(glowPulsePhase)
        val pulse = 1f - 0.5f * response * throb
        val voice = (1f + 1.2f * response) * (0.80f + 0.20f * pulse)
        val presence = glowPresence * (0.80f + 0.20f * response) * pulse
        beamStrokePaint.alpha = (presence * 255f).roundToInt().coerceIn(0, 255)

        // Soft halo only: no unblurred line, so the light melts into the panel
        // instead of drawing a hard rectangle outline just inside its edge.
        // A wide, faint wash goes first: it fades the light deep into the panel
        // so the beam has no hard inner edge that could read as a second panel.
        beamStrokePaint.strokeWidth = 9.0f * density * voice
        beamStrokePaint.maskFilter = beamBlurWide
        beamStrokePaint.alpha = (presence * 0.32f * 255f).roundToInt().coerceIn(0, 255)
        canvas.drawPath(glowBandPath, beamStrokePaint)

        beamStrokePaint.strokeWidth = 5.0f * density * voice
        beamStrokePaint.maskFilter = beamBlurOuter
        beamStrokePaint.alpha = (presence * 0.80f * 255f).roundToInt().coerceIn(0, 255)
        canvas.drawPath(glowBandPath, beamStrokePaint)

        beamStrokePaint.strokeWidth = 3.4f * density * voice
        beamStrokePaint.maskFilter = beamBlurInner
        beamStrokePaint.alpha = (presence * 255f).roundToInt().coerceIn(0, 255)
        canvas.drawPath(glowBandPath, beamStrokePaint)

        // White-hot core: only near the loudest response, and only on the
        // bright half of the throb, so it reads as a flash rather than a tint.
        val heat = ((response - 0.55f) / 0.45f).coerceIn(0f, 1f) * (1f - throb)
        if (heat > 0.01f) {
            beamStrokePaint.shader = null
            beamStrokePaint.color = blend(visualizerColor, Color.WHITE, 0.55f + 0.45f * heat)
            beamStrokePaint.maskFilter = beamBlurInner
            beamStrokePaint.strokeWidth = 2.2f * density * voice
            beamStrokePaint.alpha = (glowPresence * heat * pulse * 255f)
                .roundToInt().coerceIn(0, 255)
            canvas.drawPath(glowBandPath, beamStrokePaint)
        }

        // Mask by distance from the origin, using the same normalised space as
        // Talkify's shader (x by width, y by height).
        applyBeamMask(
            canvas, rect, ox, oy,
            0.90f * (0.92f + 0.08f * pulse), beamMaskColors, beamMaskStops,
        )

        canvas.restoreToCount(checkpoint)

        // A second, much tighter pass over the same origin: the wave peak.
        // The halo above carries the sweep; this pass concentrates the light
        // so the centre reads as a crest instead of a flat smear.
        val crest = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
        canvas.clipPath(glowClipPath)
        beamStrokePaint.shader = SweepGradient(rect.centerX(), rect.centerY(), palette, null)
        beamStrokePaint.strokeWidth = 2.4f * density * voice
        beamStrokePaint.maskFilter = beamBlurInner
        beamStrokePaint.alpha = (presence * 0.95f * 255f).roundToInt().coerceIn(0, 255)
        canvas.drawPath(glowBandPath, beamStrokePaint)

        beamStrokePaint.shader = null
        beamStrokePaint.color = blend(visualizerColor, Color.WHITE, 0.75f)
        beamStrokePaint.maskFilter = beamBlurInner
        beamStrokePaint.strokeWidth = 2.0f * density * voice
        beamStrokePaint.alpha = (presence * 0.90f * 255f).roundToInt().coerceIn(0, 255)
        canvas.drawPath(glowBandPath, beamStrokePaint)

        applyBeamMask(
            canvas, rect, ox, oy,
            (0.10f + 0.10f * response) * (0.90f + 0.10f * pulse),
            beamCrestMaskColors, beamCrestMaskStops,
        )
        canvas.restoreToCount(crest)

        beamStrokePaint.maskFilter = null
        beamStrokePaint.shader = null
        beamStrokePaint.alpha = 255
        beamMaskPaint.shader = null
        beamMaskPaint.xfermode = null
    }

    /** Fades a beam layer out with distance from the travelling origin. */
    private fun applyBeamMask(
        canvas: Canvas,
        rect: RectF,
        ox: Float,
        oy: Float,
        radius: Float,
        colors: IntArray,
        stops: FloatArray,
    ) {
        val shader = RadialGradient(0f, 0f, radius, colors, stops, Shader.TileMode.CLAMP)
        val matrix = Matrix()
        matrix.setScale(rect.width(), rect.height())
        matrix.postTranslate(ox, oy)
        shader.setLocalMatrix(matrix)
        beamMaskPaint.reset()
        beamMaskPaint.isAntiAlias = true
        beamMaskPaint.shader = shader
        beamMaskPaint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), beamMaskPaint)
        beamMaskPaint.shader = null
        beamMaskPaint.xfermode = null
    }

    /** One continuous lap around the silhouette every 6s, starting bottom-centre. */
    private fun glowSweepFraction(time: Float): Float {
        var phase = ((time / 6f) + 0.5f) % 1f
        if (phase < 0f) phase += 1f
        return phase
    }

    /**
     * The colours the sweep runs through. A user palette is closed by repeating
     * its first colour, so the gradient wraps without a seam; otherwise the
     * palette is derived from the single chosen colour.
     */
    private fun beamPalette(): IntArray {
        val custom = visualizerPalette
        if (custom.size < 2) return glowPalette(visualizerColor)
        return custom + custom[0]
    }

    /**
     * Hues around the chosen colour, sampled from a periodic curve. Because the
     * last stop continues the first, the sweep gradient wraps without a seam at
     * 3 o'clock, where the old fixed-offset palette jumped hue.
     */
    private fun glowPalette(color: Int): IntArray {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        val count = 9
        return IntArray(count) { index ->
            val angle = 2.0 * PI * index / count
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

    /**
     * Samples the inside edge of the panel once per size. Each entry holds the
     * point on the rounded rectangle, the inward normal, and the normalised
     * position around the loop; the wave is a function of that position.
     */
    private fun ensureGlowSamples(rect: RectF) {
        val width = rect.width()
        val height = rect.height()
        if (glowSamples != null &&
            glowSampleWidth == width && glowSampleHeight == height &&
            glowSampleLeft == rect.left && glowSampleTop == rect.top
        ) {
            return
        }
        glowSampleWidth = width
        glowSampleHeight = height
        glowSampleLeft = rect.left
        glowSampleTop = rect.top

        val inset = glowBandInset
        val left = rect.left + inset
        val top = rect.top + inset
        val right = rect.right - inset
        val bottom = rect.bottom - inset
        val r = (radius - inset).coerceAtLeast(0.5f * density)
        val horizontal = (right - left - 2f * r).coerceAtLeast(0f)
        val vertical = (bottom - top - 2f * r).coerceAtLeast(0f)
        val arc = (PI * r / 2.0).toFloat()
        val lengths = floatArrayOf(horizontal, arc, vertical, arc, horizontal, arc, vertical, arc)
        val total = lengths.sum()
        if (total <= 0f) {
            glowSamples = null
            return
        }
        val count = (total / (1.6f * density)).roundToInt().coerceIn(96, 512)
        val samples = Array(count) { FloatArray(5) }
        var segment = 0
        var segmentStart = 0f
        for (index in 0 until count) {
            val distance = total * index / count
            while (segment < lengths.lastIndex && distance > segmentStart + lengths[segment]) {
                segmentStart += lengths[segment]
                segment++
            }
            val t = ((distance - segmentStart) / lengths[segment].coerceAtLeast(0.0001f))
                .coerceIn(0f, 1f)
            val point = sampleGlowPoint(segment, t, left, top, right, bottom, r)
            samples[index][0] = point[0]
            samples[index][1] = point[1]
            samples[index][2] = point[2]
            samples[index][3] = point[3]
            samples[index][4] = distance / total
        }
        glowSamples = samples
    }

    /** A point and inward normal on one segment of the rounded rectangle. */
    private fun sampleGlowPoint(
        segment: Int,
        t: Float,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        r: Float,
    ): FloatArray = when (segment) {
        0 -> floatArrayOf(left + r + t * (right - left - 2f * r), top, 0f, 1f)
        1 -> {
            val a = -PI / 2 + t * PI / 2
            val c = cos(a).toFloat()
            val s = sin(a).toFloat()
            floatArrayOf(right - r + r * c, top + r + r * s, -c, -s)
        }
        2 -> floatArrayOf(right, top + r + t * (bottom - top - 2f * r), -1f, 0f)
        3 -> {
            val a = t * PI / 2
            val c = cos(a).toFloat()
            val s = sin(a).toFloat()
            floatArrayOf(right - r + r * c, bottom - r + r * s, -c, -s)
        }
        4 -> floatArrayOf(right - r - t * (right - left - 2f * r), bottom, 0f, -1f)
        5 -> {
            val a = PI / 2 + t * PI / 2
            val c = cos(a).toFloat()
            val s = sin(a).toFloat()
            floatArrayOf(left + r + r * c, bottom - r + r * s, -c, -s)
        }
        6 -> floatArrayOf(left, bottom - r - t * (bottom - top - 2f * r), 1f, 0f)
        else -> {
            val a = PI + t * PI / 2
            val c = cos(a).toFloat()
            val s = sin(a).toFloat()
            floatArrayOf(left + r + r * c, top + r + r * s, -c, -s)
        }
    }

    private fun drawMatrixKey(canvas: Canvas, barRect: RectF) {
        val insetX = 1f * density
        val insetY = 2f * density
        val keyWidth = (barRect.width() - 2 * insetX).coerceAtLeast(1f)
        val keyHeight = (barRect.height() - 2 * insetY).coerceAtLeast(1f)
        val dotSize = keyHeight / (MATRIX_ROWS + (MATRIX_ROWS - 1) * 0.5f)
        val preferredGap = dotSize * 0.5f
        var columns = floor((keyWidth + preferredGap) / (dotSize + preferredGap)).toInt()
        if (columns % 2 == 0) columns--
        columns = columns.coerceAtLeast(3)
        // Fill the exact width by widening the gaps, never the square dots.
        val dotGap = ((keyWidth - columns * dotSize) / (columns - 1))
            .coerceAtLeast(0.5f * density)
        val left = barRect.left + insetX
        val top = barRect.top + insetY
        drawMatrixCells(canvas, left, top, dotSize, dotGap, columns)
    }

    /**
     * A stack of soft, layered voice ribbons in the spirit of the iOS 9 Siri
     * wave.
     *
     * Several detuned absolute sine components are summed into a rounded
     * silhouette that is mirrored above and below the centre line. Three
     * copies share that silhouette but carry different hues and respond to the
     * microphone at different speeds, so they drift apart and overlap as the
     * voice rises. Both ends fade out, so the ribbons melt into the panel.
     */
    private fun drawWaveKey(canvas: Canvas, barRect: RectF) {
        val insetX = 2f * density
        val top = barRect.top + 2f * density
        val bottom = barRect.bottom - 2f * density
        val left = barRect.left + insetX
        val right = barRect.right - insetX
        val width = right - left
        val halfHeight = (bottom - top) / 2f
        if (width <= 0f || halfHeight <= 0f) return

        val centerY = (top + bottom) / 2f
        val now = SystemClock.uptimeMillis()
        val listening = recording
        if (listening) {
            val delta = if (waveLastFrameTime == 0L) {
                0f
            } else {
                ((now - waveLastFrameTime) / 1000f).coerceIn(0f, 0.1f)
            }
            waveLastFrameTime = now
            for (index in waveLayers.indices) {
                val layer = waveLayers[index]
                // Each layer smooths the level at its own rate, so one chases
                // quiet speech while another follows only louder passages.
                val ease = 1f - exp(-delta * layer.attack)
                waveLevels[index] += (inputLevel - waveLevels[index]) * ease
                val responsive = (waveLevels[index] * layer.gain).coerceIn(0f, 1f)
                wavePhases[index] += delta *
                    (WAVE_PHASE_BASE + WAVE_PHASE_RANGE * responsive) * layer.speed
            }
        } else if (waveSettling) {
            // Released: let the ribbons sink back to the centre line over a
            // few hundred milliseconds instead of collapsing instantly.
            val delta = if (waveLastFrameTime == 0L) {
                1f / 60f
            } else {
                ((now - waveLastFrameTime) / 1000f).coerceIn(0f, 0.1f)
            }
            waveLastFrameTime = now
            waveSettleProgress = (waveSettleProgress + delta / WAVE_SETTLE_SECONDS)
                .coerceAtMost(1f)
            for (index in waveLayers.indices) {
                waveLevels[index] *= exp(-delta * WAVE_DECAY_RATE)
                wavePhases[index] += delta * WAVE_PHASE_BASE * 0.6f * waveLayers[index].speed
            }
            if (waveSettleProgress >= 1f) {
                waveLevels.fill(0f)
                waveSettling = false
                waveLastFrameTime = 0L
            }
        } else {
            waveLastFrameTime = 0L
            waveLevels.fill(0f)
        }

        // Smoothstep the final approach so the last visible pixels reach the
        // line with zero slope instead of blinking out.
        val settle = if (waveSettling) {
            val progress = waveSettleProgress
            1f - progress * progress * (3f - 2f * progress)
        } else {
            1f
        }

        val shaders = waveShaders(left, right, centerY)
        // Draw the accents first and the chosen colour last, so silence is a
        // single flat line in the colour picked in Settings.
        for (index in waveLayers.lastIndex downTo 0) {
            val layer = waveLayers[index]
            val responsive = (waveLevels[index] * layer.gain).coerceIn(0f, 1f)
            val breath = if (listening) {
                1f + 0.045f * sin(wavePhases[index] * 0.9f + index)
            } else {
                1f
            }
            val amplitude = halfHeight * WAVE_MAX_AMPLITUDE *
                layer.amplitudeScale * sqrt(responsive) * breath * settle
            // At silence only the chosen colour should draw the flat line.
            // Accent ribbons fade in as they gain height instead of popping
            // into existence.
            val layerFade = if (index == 0) {
                1f
            } else {
                (amplitude / (2f * density)).coerceIn(0f, 1f)
            }
            if (layerFade <= 0f) continue
            val layerAlpha = (layer.alpha * layerFade).roundToInt().coerceIn(0, 255)
            traceWaveRibbon(
                wavePath,
                left,
                width,
                centerY,
                amplitude,
                wavePhases[index] + layer.phaseOffset,
            )

            // The gradient reaches full opacity in the middle and fades to
            // nothing at both tips.
            val shader = shaders[index]
            wavePaint.shader = shader
            waveFillPaint.shader = shader

            // Wide, low-alpha stroke gives this layer a soft halo.
            wavePaint.strokeWidth = 6f * density
            wavePaint.alpha = (layerAlpha * 0.12f).roundToInt().coerceIn(0, 255)
            canvas.drawPath(wavePath, wavePaint)

            waveFillPaint.alpha = (layerAlpha * 0.32f).roundToInt().coerceIn(0, 255)
            canvas.drawPath(wavePath, waveFillPaint)

            wavePaint.strokeWidth = 1.2f * density
            wavePaint.alpha = layerAlpha
            canvas.drawPath(wavePath, wavePaint)
        }
    }

    /**
     * Recomputes the three layer colours only when the chosen wave colour
     * changes. The top layer keeps that colour; the others are fixed green and
     * red hues borrowing its tone.
     */
    private fun waveLayerColors(): IntArray {
        val base = visualizerColor
        if (base != waveColorsBase) {
            for (index in waveLayers.indices) {
                waveColors[index] = layerColor(base, waveLayers[index].hue)
            }
            waveColorsBase = base
        }
        return waveColors
    }

    /** Sets a fixed hue while keeping the chosen colour's saturation/value. */
    private fun layerColor(base: Int, hue: Float): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(base, hsv)
        if (!hue.isNaN()) {
            hsv[0] = (hue + 360f) % 360f
            // Keep the accents legible even if the chosen colour is muted.
            hsv[1] = hsv[1].coerceAtLeast(0.55f)
            hsv[2] = hsv[2].coerceAtLeast(0.75f)
        }
        return Color.HSVToColor(Color.alpha(base), hsv)
    }

    /**
     * Caches a horizontal edge-fade shader per layer. Each shader is the
     * layer's solid hue at the centre, turning transparent at both tips.
     */
    private fun waveShaders(
        left: Float,
        right: Float,
        centerY: Float,
    ): Array<LinearGradient?> {
        val base = visualizerColor
        if (base != waveShadersBase ||
            left != waveShadersLeft ||
            right != waveShadersRight ||
            centerY != waveShadersCenterY
        ) {
            val colors = waveLayerColors()
            for (index in waveLayers.indices) {
                val color = colors[index]
                val clear = Color.argb(
                    0,
                    Color.red(color),
                    Color.green(color),
                    Color.blue(color),
                )
                waveShaderCache[index] = LinearGradient(
                    left,
                    centerY,
                    right,
                    centerY,
                    intArrayOf(clear, color, color, clear),
                    floatArrayOf(0f, WAVE_EDGE_FADE, 1f - WAVE_EDGE_FADE, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            waveShadersBase = base
            waveShadersLeft = left
            waveShadersRight = right
            waveShadersCenterY = centerY
        }
        return waveShaderCache
    }

    /** Sums the weighted absolute components into one soft, tapering hump. */
    private fun waveShape(u: Float, phase: Float): Float {
        var total = 0f
        var weights = 0f
        for (component in waveComponents) {
            val angle = u * component.cycles * TWO_PI + component.offset - phase * component.speed
            total += abs(sin(angle)) * component.weight
            weights += component.weight
        }
        val body = (total / weights).pow(WAVE_CREST_SHARPEN)
        // A narrower taper pulls the motion into the centre and makes the
        // shoulders of the hump fall away more steeply.
        val taper = sin(PI.toFloat() * u).coerceAtLeast(0f).pow(WAVE_TAPER_POWER)
        return body * taper
    }

    /**
     * Builds a closed ribbon: the shape along the top, mirrored back along the
     * bottom. Quadratics through the midpoints keep it rounded without needing
     * hundreds of straight segments.
     */
    private fun traceWaveRibbon(
        path: Path,
        left: Float,
        width: Float,
        centerY: Float,
        amplitude: Float,
        phase: Float,
    ) {
        path.rewind()
        val samples = 64
        val step = 1f / samples

        var previousX = left
        var previousY = centerY - waveShape(0f, phase) * amplitude
        path.moveTo(previousX, previousY)
        for (index in 1..samples) {
            val u = index * step
            val x = left + u * width
            val y = centerY - waveShape(u, phase) * amplitude
            path.quadTo(previousX, previousY, (previousX + x) * 0.5f, (previousY + y) * 0.5f)
            previousX = x
            previousY = y
        }
        path.lineTo(previousX, previousY)

        previousX = left + width
        previousY = centerY + waveShape(1f, phase) * amplitude
        path.lineTo(previousX, previousY)
        for (index in samples - 1 downTo 0) {
            val u = index * step
            val x = left + u * width
            val y = centerY + waveShape(u, phase) * amplitude
            path.quadTo(previousX, previousY, (previousX + x) * 0.5f, (previousY + y) * 0.5f)
            previousX = x
            previousY = y
        }
        path.close()
    }

    /**
     * Port of voxtype-ui's DotMatrix: a square-dot hill. The reference is 27×6;
     * here the dot size fills the key height and the column count grows to fill
     * its width, with the capacity silhouette resampled to that count. The
     * centre columns carry the loudest dots, outer shoulders taper away, and
     * inactive dots stay at 20% so the grid is always readable.
     *
     * Idle is a two-row baseline through the middle of the grid, so the bar
     * reads as centred whether it is quiet or loud; speech grows it out to the
     * capacity silhouette.
     */
    private fun drawMatrixCells(
        canvas: Canvas,
        left: Float,
        top: Float,
        side: Float,
        gap: Float,
        columns: Int,
    ) {
        val capacities = capacitiesFor(columns)
        dotPaint.color = visualizerColor
        val counts = if (!ValueAnimator.areAnimatorsEnabled()) {
            if (recording) {
                capacities
            } else {
                IntArray(columns) { minOf(MATRIX_BASELINE_ROWS, capacities[it]) }
            }
        } else {
            activeCounts(inputLevel, SystemClock.uptimeMillis() / 1000f, capacities)
        }
        val step = side + gap
        for (column in 0 until columns) {
            val count = counts[column]
            val start = startRow(count)
            val horizontal = horizontalOpacity(column, columns)
            for (row in 0 until MATRIX_ROWS) {
                val opacity = if (row < start || row >= start + count) {
                    MATRIX_INACTIVE_OPACITY
                } else {
                    val center = start + (count - 1) / 2f
                    val vertical = when {
                        abs(row - center) <= 0.5f -> 1f
                        abs(row - center) <= 1.5f -> 0.8f
                        abs(row - center) <= 2.5f -> 0.6f
                        else -> 0.4f
                    }
                    min(horizontal, vertical)
                }
                dotPaint.alpha = (opacity * 255f).roundToInt().coerceIn(0, 255)
                val x = left + column * step
                val y = top + row * step
                canvas.drawRect(x, y, x + side, y + side, dotPaint)
            }
        }
    }

    private fun activeCounts(amplitude: Float, time: Float, capacities: IntArray): IntArray {
        val level = amplitude.coerceIn(0f, 1f)
        if (level >= 0.95f) return capacities.copyOf()
        val columns = capacities.size
        val result = IntArray(columns)
        val center = (columns - 1) / 2
        var previous = 1
        val jitterFrame = floor(time * 25f).toInt()
        for (column in 0..center) {
            val capacity = capacities[column]
            // Quiet is the balanced baseline; loudness grows it to the silhouette.
            val baseline = minOf(MATRIX_BASELINE_ROWS, capacity)
            val weight = 0.85f + 0.15f * (1f - abs(column - center) / center.coerceAtLeast(1))
            val jitter = noise(column + jitterFrame * 17) * 0.45f * level
            val count = (baseline + level * (capacity - baseline) * weight + jitter)
                .roundToInt()
                .coerceIn(maxOf(previous, baseline), capacity)
            result[column] = count
            result[columns - 1 - column] = count
            previous = count
        }
        return result
    }

    private var cachedColumns = -1
    private var cachedCapacities = IntArray(0)

    /** Linear resample of the 27-column Voxtype silhouette to any odd width. */
    private fun capacitiesFor(columns: Int): IntArray {
        if (columns == cachedColumns) return cachedCapacities
        val last = matrixCapacities.size - 1
        val result = IntArray(columns)
        for (column in 0 until columns) {
            val position = if (columns == 1) {
                last / 2f
            } else {
                column.toFloat() / (columns - 1) * last
            }
            val lower = floor(position).toInt().coerceIn(0, last)
            val upper = (lower + 1).coerceAtMost(last)
            val fraction = position - lower
            val value = matrixCapacities[lower] * (1f - fraction) + matrixCapacities[upper] * fraction
            result[column] = value.roundToInt().coerceIn(1, MATRIX_ROWS)
        }
        cachedColumns = columns
        cachedCapacities = result
        return result
    }

    private fun startRow(count: Int): Int = ((MATRIX_ROWS - count) / 2f).roundToInt()

    private fun horizontalOpacity(column: Int, columns: Int): Float {
        val center = (columns - 1) / 2f
        val unit = ((columns - 1) / 2f).coerceAtLeast(1f)
        val normalized = abs(column - center) / unit
        return when {
            normalized <= 0.155f -> 1f
            normalized <= 0.385f -> 0.8f
            normalized <= 0.615f -> 0.6f
            else -> 0.4f
        }
    }

    private fun noise(seed: Int): Float {
        val value = sin(seed * 127.1 + 311.7) * 43758.5453
        return ((value - floor(value)) * 2 - 1).toFloat()
    }

    private fun drawKey(canvas: Canvas, rect: RectF, key: Key, isPressed: Boolean, text: (Key) -> String) {
        if (key.type == KeyType.SPACER || key.type == KeyType.MIC) return

        val shiftActive = key.type == KeyType.SHIFT && (shift || capsLock)
        val actionEnter = key.type == KeyType.ENTER && editorAction != EditorAction.RETURN
        val activeTab = key.type == KeyType.TAB && key.category == emojiCategory
        val inset = if (isPressed) 1f * density else 0f
        val left = rect.left + inset
        val top = rect.top + inset
        val right = rect.right - inset
        val bottom = rect.bottom - inset

        keyPaint.color = when {
            actionEnter -> if (isPressed) accentPressed else accentColor
            shiftActive || activeTab -> activeBg
            isPressed -> pressedBg
            key.isSpecial -> specialBg
            else -> keyBg
        }
        canvas.drawRoundRect(left, top, right, bottom, radius, radius, keyPaint)

        borderPaint.color = when {
            actionEnter -> accentColor
            shiftActive || activeTab -> accentColor
            isPressed -> pressedBorder
            key.isSpecial -> specialBorderColor
            else -> borderColor
        }
        canvas.drawRoundRect(left, top, right, bottom, radius, radius, borderPaint)

        val centerX = rect.centerX()
        val centerY = rect.centerY()
        if (key.type == KeyType.SPACE) {
            val half = min(rect.width() * 0.09f, spaceRailMax)
            spacePaint.color = if (isPressed) accentColor else mutedColor
            canvas.drawLine(centerX - half, centerY, centerX + half, centerY, spacePaint)
            return
        }

        if (actionEnter) {
            val label = context.getString(editorAction.labelRes)
            labelPaint.textSize = rect.height() * 0.26f
            labelPaint.color = onAccentColor
            val baseline = centerY - (labelPaint.descent() + labelPaint.ascent()) / 2f
            canvas.drawText(label, centerX, baseline, labelPaint)
            return
        }

        val drawable = when {
            key.type == KeyType.SHIFT && capsLock -> iconFor(R.drawable.ic_shift_lock)
            key.icon != 0 -> iconFor(key.icon)
            else -> null
        }
        if (drawable != null) {
            val half = (rect.height() * iconHalf).roundToInt() / 2
            val cx = centerX.roundToInt()
            val cy = centerY.roundToInt()
            drawable.setBounds(cx - half, cy - half, cx + half, cy + half)
            drawable.setTint(
                when {
                    shiftActive -> accentColor
                    key.isSpecial -> mutedColor
                    else -> labelColor
                },
            )
            drawable.draw(canvas)
        } else {
            val label = text(key)
            if (label.isNotEmpty()) {
                val fontSize = when {
                    isEmojiLabel(label) -> 0.58f
                    key.isSpecial -> 0.30f
                    else -> 0.38f
                }
                labelPaint.textSize = rect.height() * fontSize
                labelPaint.color = when {
                    isPressed -> accentColor
                    activeTab -> accentColor
                    key.isSpecial -> mutedColor
                    else -> labelColor
                }
                val baseline = centerY - (labelPaint.descent() + labelPaint.ascent()) / 2f
                canvas.drawText(label, centerX, baseline, labelPaint)
            }
        }

        // A tiny dot marks the keys that reveal more symbols on a long press.
        if (key.alternates.isNotEmpty()) {
            dotPaint.color = if (isPressed) accentColor else mutedColor
            dotPaint.alpha = if (isPressed) 190 else 95
            canvas.drawCircle(
                right - 5.5f * density,
                bottom - 5.5f * density,
                1.6f * density,
                dotPaint,
            )
        }
    }

    /** A Gboard-style magnified label above the pressed letter. */
    private fun drawPreview(canvas: Canvas, rect: RectF, key: Key) {
        val label = if (shift || capsLock) key.label.uppercase() else key.label
        val bubbleWidth = rect.width() * 1.15f
        val bubbleHeight = rect.height() * 1.35f
        val centerX = rect.centerX()
        val maxLeft = width - bubbleWidth - 2f * density
        val left = (centerX - bubbleWidth / 2f).coerceIn(2f * density, maxLeft)
        val bottom = rect.top - 4f * density
        val top = (bottom - bubbleHeight).coerceAtLeast(2f * density)

        previewPaint.color = keyBg
        canvas.drawRoundRect(left, top, left + bubbleWidth, bottom, radius, radius, previewPaint)
        canvas.drawRoundRect(left, top, left + bubbleWidth, bottom, radius, radius, previewBorderPaint)

        labelPaint.textSize = (bottom - top) * if (isEmojiLabel(label)) 0.62f else 0.42f
        labelPaint.color = labelColor
        val baseline = (top + bottom) / 2f - (labelPaint.descent() + labelPaint.ascent()) / 2f
        canvas.drawText(label, left + bubbleWidth / 2f, baseline, labelPaint)
    }

    /**
     * A Gboard-style strip of alternate symbols above the held key. The first
     * alternate is selected when the strip opens, so holding and releasing a
     * key types it; sliding left or right picks another one.
     */
    private fun drawAltPopup(canvas: Canvas) {
        val popup = altPopup ?: return
        val labels = popup.key.alternates
        if (labels.isEmpty()) return
        val (panel, cells) = altPopupGeometry(popup.keyRect, labels.size)
        val cellRadius = radius * 0.7f

        previewPaint.color = keyBg
        canvas.drawRoundRect(panel, radius, radius, previewPaint)
        previewBorderPaint.color = borderColor
        canvas.drawRoundRect(panel, radius, radius, previewBorderPaint)

        cells.forEachIndexed { index, cell ->
            val selected = index == popup.selected
            if (selected) {
                previewPaint.color = activeBg
                canvas.drawRoundRect(cell, cellRadius, cellRadius, previewPaint)
                previewBorderPaint.color = accentColor
                canvas.drawRoundRect(cell, cellRadius, cellRadius, previewBorderPaint)
            }
            val label = labels[index]
            labelPaint.textSize = cell.height() * 0.42f
            labelPaint.color = if (selected) accentColor else labelColor
            val baseline = cell.centerY() -
                (labelPaint.descent() + labelPaint.ascent()) / 2f
            canvas.drawText(label, cell.centerX(), baseline, labelPaint)
        }
    }

    /** Panel and per-character cells for [count] alternates above [keyRect]. */
    private fun altPopupGeometry(keyRect: RectF, count: Int): Pair<RectF, List<RectF>> {
        val cellHeight = keyRect.height() * 1.15f
        val innerGap = 2f * density
        val maxPanelWidth = (width - 2 * padding).coerceAtLeast(1f)
        val cellWidth = min(
            keyRect.width() * 1.15f,
            (maxPanelWidth - 2 * padding - (count - 1) * innerGap) / count,
        ).coerceAtLeast(1f)
        val stripWidth = cellWidth * count + (count - 1) * innerGap
        val panelHeight = cellHeight + 2 * padding
        val keyCenter = keyRect.centerX()

        // Keep the first alternate on the key so a hold-and-release types it.
        // The rest of the strip grows toward whichever side has room, which
        // keeps every character reachable on keys near an edge.
        val canGrowRight = keyCenter + stripWidth - cellWidth / 2f <= width - padding
        val canGrowLeft = keyCenter - stripWidth + cellWidth / 2f >= padding
        val growRight = when {
            canGrowRight && canGrowLeft -> keyCenter <= width / 2f
            else -> canGrowRight
        }
        val direction = if (growRight) 1f else -1f

        // Prefer the space above the key; drop below it only when the strip
        // would leave the top of the keyboard.
        var top = keyRect.top - gap - panelHeight
        if (top < padding) top = keyRect.bottom + gap

        val cells = List(count) { index ->
            val cellLeft = keyCenter - cellWidth / 2f +
                direction * index * (cellWidth + innerGap)
            RectF(cellLeft, top + padding, cellLeft + cellWidth, top + padding + cellHeight)
        }
        val stripLeft = cells.minOf { it.left }
        val stripRight = cells.maxOf { it.right }
        // Only an extremely wide strip can still overflow; nudge it back inside.
        val shift = when {
            stripLeft < padding -> padding - stripLeft
            stripRight > width - padding -> width - padding - stripRight
            else -> 0f
        }
        val panel = RectF(
            stripLeft + shift - padding,
            top,
            stripRight + shift + padding,
            top + panelHeight,
        )
        return panel to cells.map {
            RectF(it.left + shift, it.top, it.right + shift, it.bottom)
        }
    }

    private fun keyDescription(key: Key): String = when (key.type) {
        KeyType.SPACE -> context.getString(R.string.key_space)
        KeyType.DEL -> context.getString(R.string.key_backspace)
        KeyType.SHIFT -> context.getString(
            when {
                capsLock -> R.string.key_caps_lock
                shift -> R.string.key_shift_on
                else -> R.string.key_shift
            },
        )
        KeyType.ENTER -> if (editorAction != EditorAction.RETURN) {
            context.getString(editorAction.labelRes)
        } else {
            context.getString(R.string.key_enter)
        }
        KeyType.PAGE -> context.getString(
            when (key.page) {
                Page.SYMBOLS -> R.string.key_symbols
                Page.EMOJI -> R.string.key_emoji
                else -> R.string.key_letters
            },
        )
        KeyType.TAB -> context.getString(categoryLabelRes(key.category))
        KeyType.MIC -> context.getString(if (recording) R.string.mic_stop else R.string.mic_start)
        KeyType.LETTER -> if (key.alternates.isEmpty()) {
            key.label
        } else {
            context.getString(
                R.string.key_with_alternates,
                key.label,
                key.alternates.joinToString(", "),
            )
        }
        KeyType.SPACER -> ""
    }

    private fun showPage(target: Page) {
        if (target == Page.EMOJI && page != Page.EMOJI) {
            // Opening the picker always starts on recents, the first tab.
            emojiCategory = EmojiStore.RECENTS
            emojiPage = 0
            rebuildEmojiPage()
        }
        page = target
        presses.values.forEach { cancelAltPress(it) }
        presses.clear()
        altPopup = null
        previewPointer = -1
        clearPreview()
        layoutKeys(width, height)
        if (::accessibilityHelper.isInitialized) accessibilityHelper.invalidateRoot()
        invalidate()
    }

    private fun showPreview(pointerId: Int, rect: RectF, key: Key) {
        previewPointer = pointerId
        previewKey = key
        previewRect = rect
    }

    private fun clearPreview() {
        previewPointer = -1
        previewKey = null
        previewRect = null
    }

    /** Opens the alternate strip once a key with alternates has been held. */
    private fun openAltPopup(pointerId: Int) {
        val press = presses[pointerId] ?: return
        val key = press.key ?: return
        val rect = press.rect ?: return
        if (key.alternates.isEmpty() || press.dragged || altPopup != null) return
        press.longPressed = true
        clearPreview()
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        altPopup = AltPopup(pointerId, key, rect)
        invalidate()
    }

    private fun cancelAltPress(press: PointerPress) {
        press.altRunnable?.let { handler.removeCallbacks(it) }
        press.altRunnable = null
    }

    /** Maps the finger's x position onto one of the strip's cells. */
    private fun updateAltSelection(x: Float) {
        val popup = altPopup ?: return
        val count = popup.key.alternates.size
        if (count == 0) return
        val (_, cells) = altPopupGeometry(popup.keyRect, count)
        val index = cells.indexOfFirst { x >= it.left && x <= it.right }
            .takeIf { it >= 0 }
            ?: cells.indices.minByOrNull { abs(cells[it].centerX() - x) }
            ?: 0
        if (index != popup.selected) {
            popup.selected = index
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            invalidate()
        }
    }

    /** Acts on a key as the finger lands; returns false when the key acts on release instead. */
    private fun actOnPress(key: Key): Boolean = when (key.type) {
        // These wait for the lift so a thumb grazing them does nothing.
        // Shift waits too, so a hold can turn on caps lock.
        KeyType.PAGE, KeyType.ENTER, KeyType.SHIFT -> false
        KeyType.TAB -> {
            showCategory(key.category ?: EmojiStore.RECENTS)
            true
        }
        KeyType.DEL -> {
            listener?.onKey(key)
            startDeleteRepeat(key)
            true
        }
        // Emoji wait for the lift, so dragging across the grid pages it instead of typing.
        // Keys with alternates also wait, so holding one can open its symbol strip.
        else -> if (isEmojiKey(key) || key.alternates.isNotEmpty()) {
            false
        } else {
            listener?.onKey(key)
            true
        }
    }

    private fun startDeleteRepeat(key: Key) {
        repeatKey = key
        handler.postDelayed(deleteRepeat, DELETE_INITIAL_MS)
    }

    private fun stopDeleteRepeat() {
        repeatKey = null
        handler.removeCallbacks(deleteRepeat)
    }

    override fun onDetachedFromWindow() {
        stopDeleteRepeat()
        handler.removeCallbacks(enterLongPress)
        handler.removeCallbacks(shiftLongPress)
        presses.values.forEach { cancelAltPress(it) }
        presses.clear()
        altPopup = null
        clearPreview()
        super.onDetachedFromWindow()
    }

    override fun performClick(): Boolean {
        // Keys report through Listener.onKey instead of an OnClickListener.
        return super.performClick()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val index = event.actionIndex
                val x = event.getX(index)
                val y = event.getY(index)
                // The AI strip owns the whole bar while a suggestion is shown.
                if (aiState == AiState.SUGGESTION) {
                    when {
                        applyButtonHitRect.contains(x, y) -> {
                            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            listener?.onAiApply()
                        }
                        dismissButtonHitRect.contains(x, y) -> {
                            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            listener?.onAiDismiss()
                        }
                    }
                    return true
                }
                if (aiState == AiState.POLISHING) {
                    if (talkButtonHitRect.contains(x, y)) {
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        listener?.onAiCancel()
                    }
                    return true
                }
                if (micPointer < 0 && talkButtonHitRect.contains(x, y)) {
                    micPointer = event.getPointerId(index)
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    holdingMic = true
                    invalidate()
                    listener?.onKeyDown(MIC_KEY)
                    return true
                }
                val entry = hitEntry(x, y)
                val key = entry?.second
                val press = PointerPress(key, entry?.first, x, y)
                presses[event.getPointerId(index)] = press
                if (key != null) {
                    if (key.type == KeyType.LETTER) showPreview(event.getPointerId(index), entry!!.first, key)
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    listener?.onKeyDown(key)
                    press.acted = actOnPress(key)
                    when (key.type) {
                        // Held: a line break. Tapped: the editor action, on release.
                        KeyType.ENTER ->
                            handler.postDelayed(enterLongPress, ENTER_LONG_PRESS_MS)
                        // Held: caps lock. Tapped: one-shot shift, on release.
                        KeyType.SHIFT ->
                            handler.postDelayed(shiftLongPress, SHIFT_LONG_PRESS_MS)
                        else -> Unit
                    }
                    if (key.alternates.isNotEmpty()) {
                        val pointerId = event.getPointerId(index)
                        val runnable = Runnable { openAltPopup(pointerId) }
                        press.altRunnable = runnable
                        handler.postDelayed(runnable, ALT_LONG_PRESS_MS)
                    }
                }
                invalidate()
                // Consume even a gap hit, otherwise the rest of the gesture is lost.
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                for (index in 0 until event.pointerCount) {
                    val pointerId = event.getPointerId(index)
                    val press = presses[pointerId] ?: continue
                    val x = event.getX(index)
                    val y = event.getY(index)

                    // While the alternate strip is open, horizontal movement
                    // chooses a character instead of dragging the keyboard.
                    if (altPopup?.pointerId == pointerId) {
                        updateAltSelection(x)
                        continue
                    }

                    if (!press.dragged) {
                        val dx = x - press.originX
                        val dy = y - press.originY
                        if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                            press.dragged = true
                            // A deliberate slide is not a long press; only keep
                            // waiting once the strip is actually open.
                            cancelAltPress(press)
                            if (previewPointer == pointerId) clearPreview()
                            invalidate()
                        }
                    }

                    // A sideways drag on the emoji grid flips pages instead of typing.
                    if (press.dragged && page == Page.EMOJI) {
                        val key = press.key
                        if (key != null && isEmojiKey(key)) {
                            val dx = x - press.originX
                            if (abs(dx) > swipeDistance && turnEmojiPage(if (dx < 0) 1 else -1)) {
                                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                press.paged = true
                                press.originX = x
                            }
                            continue
                        }
                    }

                    val key = press.key
                    if (press.dragged || key?.type != KeyType.LETTER) continue
                    val entry = hitEntry(x, y)
                    val over = entry?.second
                    if (over != null && over.type == KeyType.LETTER) {
                        if (previewPointer != pointerId || previewKey != over) {
                            showPreview(pointerId, entry!!.first, over)
                            invalidate()
                        }
                    } else if (previewPointer == pointerId) {
                        clearPreview()
                        invalidate()
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val index = event.actionIndex
                val pointerId = event.getPointerId(index)
                if (pointerId == micPointer) {
                    micPointer = -1
                    holdingMic = false
                    invalidate()
                    listener?.onKeyUp(MIC_KEY)
                    return true
                }
                val press = presses.remove(pointerId)
                if (previewPointer == pointerId) clearPreview()
                press?.let { cancelAltPress(it) }
                val popup = altPopup
                if (popup != null && popup.pointerId == pointerId) {
                    altPopup = null
                    val alternate = popup.key.alternates.getOrNull(popup.selected)
                    if (alternate != null) {
                        performClick()
                        listener?.onKey(
                            popup.key.copy(label = alternate, alternates = emptyList()),
                        )
                    }
                    invalidate()
                    return true
                }
                val key = press?.key
                if (press != null && key != null) {
                    val tapped = hitEntry(event.getX(index), event.getY(index))?.second == key
                    when (key.type) {
                        KeyType.ENTER -> {
                            handler.removeCallbacks(enterLongPress)
                            if (!press.longPressed && tapped) {
                                performClick()
                                listener?.onKey(key)
                            }
                        }
                        KeyType.SHIFT -> {
                            handler.removeCallbacks(shiftLongPress)
                            if (!press.longPressed && tapped) {
                                performClick()
                                listener?.onKey(key)
                            }
                        }
                        KeyType.PAGE -> if (tapped) showPage(key.page ?: Page.LETTERS)
                        KeyType.DEL -> stopDeleteRepeat()
                        KeyType.TAB -> Unit // acted on press
                        // Emoji commit here; the rest already acted when the finger landed.
                        else -> if (!press.acted && !press.paged && tapped) {
                            performClick()
                            listener?.onKey(key)
                            if (isEmojiKey(key)) recordEmoji(key.label)
                        }
                    }
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                stopDeleteRepeat()
                handler.removeCallbacks(enterLongPress)
                handler.removeCallbacks(shiftLongPress)
                clearPreview()
                val wasHoldingMic = holdingMic
                holdingMic = false
                micPointer = -1
                presses.values.forEach { cancelAltPress(it) }
                presses.clear()
                altPopup = null
                invalidate()
                if (wasHoldingMic) listener?.onKeyUp(MIC_KEY)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun relayout() {
        if (width > 0 && height > 0) layoutKeys(width, height)
    }

    private fun hitEntry(x: Float, y: Float): Pair<RectF, Key>? =
        keyRects.firstOrNull { (rect, key) ->
            key.type != KeyType.SPACER && rect.contains(x, y)
        }

    /**
     * Emoji glyphs need a bigger cap height than letters: they are drawn from the
     * system emoji font, whose ink box is much smaller than a latin one at the
     * same text size.
     */
    private fun isEmojiLabel(label: String): Boolean {
        if (label.isEmpty()) return false
        val codePoint = label.codePointAt(0)
        return codePoint in 0x1F1E6..0x1FAFF || // flags and the emoji planes
            codePoint in 0x2600..0x27BF || // misc symbols and dingbats
            codePoint in 0x2B00..0x2BFF ||
            codePoint in 0x2300..0x23FF || // ⌚ ⏰ ⏳
            codePoint in 0x2190..0x21FF ||
            codePoint in 0x25A0..0x25FF
    }

    private fun categoryLabelRes(id: String?): Int = when (id) {
        EmojiStore.RECENTS -> R.string.emoji_cat_recents
        "smileys" -> R.string.emoji_cat_smileys
        "people" -> R.string.emoji_cat_people
        "animals" -> R.string.emoji_cat_animals
        "food" -> R.string.emoji_cat_food
        "travel" -> R.string.emoji_cat_travel
        "activities" -> R.string.emoji_cat_activities
        "objects" -> R.string.emoji_cat_objects
        "symbols" -> R.string.emoji_cat_symbols
        "flags" -> R.string.emoji_cat_flags
        else -> R.string.key_emoji
    }

    private companion object {
        const val MIC_ID = 10_000
        const val APPLY_ID = 10_002
        const val DISMISS_ID = 10_003
        const val DELETE_INITIAL_MS = 400L
        const val DELETE_REPEAT_MS = 55L
        const val ENTER_LONG_PRESS_MS = 400L
        const val SHIFT_LONG_PRESS_MS = 400L
        const val ALT_LONG_PRESS_MS = 350L

        /** Base id for the per-alternate accessibility actions on one key. */
        const val ALT_ACTION_BASE = 0x0100_0100
        const val ALT_ACTION_LIMIT = 16
        const val MATRIX_ROWS = 6
        const val TWO_PI = 6.2831855f
        const val MATRIX_INACTIVE_OPACITY = 0.2f
        const val MATRIX_BASELINE_ROWS = 2
        const val WAVE_MAX_AMPLITUDE = 0.92f
        const val WAVE_TAPER_POWER = 2.8f
        const val WAVE_CREST_SHARPEN = 1.2f
        const val WAVE_PHASE_BASE = 2.0f
        const val WAVE_PHASE_RANGE = 2.4f
        const val WAVE_DECAY_RATE = 6f
        const val WAVE_SETTLE_SECONDS = 0.75f
        const val WAVE_EDGE_FADE = 0.20f
        const val AI_BAR_BORDER = 0xFF8AB4F8.toInt()
        const val AI_SHIMMER_PERIOD_SEC = 1.45f
        const val AI_SPARKLE_DEG_PER_SEC = 150f
        const val AI_TRANSITION_MS = 220L
        const val EMOJI_COLUMNS = 10
        const val EMOJI_GRID_ROWS = 2
        const val EMOJI_PER_PAGE = EMOJI_COLUMNS * EMOJI_GRID_ROWS
        const val DOTS_HEIGHT = 12f
        val MIC_KEY = Key(KeyType.MIC, "", 0, 1f, true)
        val SPACER_KEY = Key(KeyType.SPACER, "", 0, 1f, false)
    }
}
