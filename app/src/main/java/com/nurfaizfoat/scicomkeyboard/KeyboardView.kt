package com.nurfaizfoat.scicomkeyboard

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.customview.widget.ExploreByTouchHelper
import org.xmlpull.v1.XmlPullParser
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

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

    enum class KeyType { LETTER, SPACE, DEL, SHIFT, ENTER, PAGE, SPACER, MIC }

    data class Key(
        val type: KeyType,
        val label: String,
        val icon: Int,
        val weight: Float,
        val isSpecial: Boolean,
    )

    interface Listener {
        /** Fired on release for every key that is not a page switch. */
        fun onKey(key: Key)

        /** Fired when a key goes down; the microphone uses it to start capture. */
        fun onKeyDown(key: Key) {}

        /** Fired when a held key is released or the gesture is cancelled. */
        fun onKeyUp(key: Key) {}

        /** Accessibility click: toggles dictation without needing a hold. */
        fun onMicClick() {}
    }

    var listener: Listener? = null

    /** Caps-lock style state for the letter keys. */
    var shift = false
        set(value) {
            field = value
            if (::accessibilityHelper.isInitialized) accessibilityHelper.invalidateRoot()
            invalidate()
        }

    /** True while the microphone is capturing, which turns the voice bar red. */
    var recording = false
        set(value) {
            field = value
            if (!value) inputLevel = 0f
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

    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
    }
    private val toolbarPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = recordingColor
    }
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

    private val icons = mutableMapOf<Int, Drawable?>()
    private val handler = Handler(Looper.getMainLooper())

    private var letterRows: List<List<Key>> = emptyList()
    private var symbolRows: List<List<Key>> = emptyList()
    private var showingSymbols = false

    private val rows: List<List<Key>>
        get() = if (showingSymbols) symbolRows else letterRows

    private var keyRects: List<Pair<RectF, Key>> = emptyList()
    private var pressedKey: Key? = null
    private var previewKey: Key? = null
    private var previewRect: RectF? = null

    /** The voice bar stays held even if the finger slides off it. */
    private var holdingMic = false
    private var repeatKey: Key? = null

    private var toolbarHeight = 0f
    private val matrixKeyRect = RectF()
    private val talkButtonRect = RectF()
    private val talkButtonHitRect = RectF()

    private val deleteRepeat = object : Runnable {
        override fun run() {
            val key = repeatKey ?: return
            listener?.onKey(key)
            handler.postDelayed(this, DELETE_REPEAT_MS)
        }
    }

    private lateinit var accessibilityHelper: ExploreByTouchHelper

    init {
        letterRows = loadLayout(R.xml.keyboard_layout)
        symbolRows = loadLayout(R.xml.keyboard_symbols)
        accessibilityHelper = object : ExploreByTouchHelper(this) {
            override fun getVirtualViewAt(x: Float, y: Float): Int {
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
                virtualViewIds.add(MIC_ID)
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
                        if (recording) R.string.mic_stop else R.string.mic_start,
                    )
                    node.setBoundsInParent(Rect().also { talkButtonHitRect.round(it) })
                    return
                }

                val entry = keyRects.getOrNull(virtualViewId) ?: return
                val key = entry.second
                node.contentDescription = keyDescription(key)
                if (key.type == KeyType.SHIFT) {
                    node.isCheckable = true
                    node.isChecked = shift
                }
                node.setBoundsInParent(Rect().also { entry.first.round(it) })
            }

            override fun onPerformActionForVirtualView(
                virtualViewId: Int,
                action: Int,
                arguments: Bundle?,
            ): Boolean {
                if (action != AccessibilityNodeInfoCompat.ACTION_CLICK) return false
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)

                if (virtualViewId == MIC_ID) {
                    listener?.onMicClick()
                    accessibilityHelper.invalidateRoot()
                    return true
                }

                val key = keyRects.getOrNull(virtualViewId)?.second ?: return false
                if (key.type == KeyType.PAGE) {
                    togglePage()
                } else {
                    listener?.onKeyUp(key)
                    listener?.onKey(key)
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
        val icon = when (iconName) {
            "shift" -> R.drawable.ic_shift
            "backspace" -> R.drawable.ic_backspace
            "enter" -> R.drawable.ic_enter
            else -> 0
        }
        return Key(type, label, icon, weight, type != KeyType.LETTER && type != KeyType.SPACER)
    }

    private fun iconFor(resId: Int): Drawable? = icons.getOrPut(resId) {
        context.getDrawable(resId)?.mutate()
    }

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
        val buttonWidth = hintPaint.measureText(
            context.getString(R.string.keyboard_hint_hold),
        ) + 32f * density
        val voiceGap = 8f * density
        val buttonLeft = (barRight - buttonWidth).coerceAtLeast(barLeft + 1f)
        talkButtonRect.set(buttonLeft, barTop, barRight, barBottom)
        talkButtonHitRect.set(
            buttonLeft,
            0f,
            barRight,
            maxOf(toolbarHeight, 48f * density),
        )
        matrixKeyRect.set(barLeft, barTop, (buttonLeft - voiceGap).coerceAtLeast(barLeft + 1f), barBottom)

        val contentTop = toolbarHeight + padding
        val contentHeight = height - contentTop - padding
        if (contentHeight <= 0) {
            keyRects = emptyList()
            return
        }
        val rowHeight = contentHeight / rows.size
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
        for ((rect, key) in keyRects) {
            drawKey(canvas, rect, key, key == pressedKey, text)
        }
        previewKey?.let { key -> previewRect?.let { rect -> drawPreview(canvas, rect, key) } }

        if (recording && ValueAnimator.areAnimatorsEnabled()) postInvalidateOnAnimation()
    }

    /** Letter labels depend on the shift state, so they are computed once. */
    private fun textFor(): (Key) -> String = { key ->
        when (key.type) {
            KeyType.LETTER -> if (shift) key.label.uppercase() else key.label
            else -> key.label
        }
    }

    private fun drawToolbar(canvas: Canvas) {
        // Two keys share the strip: a read-only dot-matrix display on the left,
        // and a hug-content talk button on the right.
        val active = holdingMic || recording

        toolbarPaint.color = matrixBg
        canvas.drawRoundRect(matrixKeyRect, radius, radius, toolbarPaint)
        borderPaint.color = if (recording) recordingColor else matrixBorder
        canvas.drawRoundRect(matrixKeyRect, radius, radius, borderPaint)

        toolbarPaint.color = if (active) activeBg else toolbarBg
        canvas.drawRoundRect(talkButtonRect, radius, radius, toolbarPaint)
        borderPaint.color = if (active) accentColor else borderColor
        canvas.drawRoundRect(talkButtonRect, radius, radius, borderPaint)

        val label = context.getString(
            if (holdToTalk) R.string.keyboard_hint_hold else R.string.keyboard_hint_tap,
        )
        hintPaint.textSize = toolbarHeight * 0.30f
        hintPaint.textAlign = Paint.Align.CENTER
        hintPaint.color = if (active) accentColor else mutedColor
        val baseline = talkButtonRect.centerY() -
            (hintPaint.descent() + hintPaint.ascent()) / 2f
        canvas.drawText(label, talkButtonRect.centerX(), baseline, hintPaint)

        drawMatrixKey(canvas)
    }

    private fun drawMatrixKey(canvas: Canvas) {
        val insetX = 1f * density
        val insetY = 2f * density
        val keyWidth = (matrixKeyRect.width() - 2 * insetX).coerceAtLeast(1f)
        val keyHeight = (matrixKeyRect.height() - 2 * insetY).coerceAtLeast(1f)
        val dotSize = keyHeight / (MATRIX_ROWS + (MATRIX_ROWS - 1) * 0.5f)
        val preferredGap = dotSize * 0.5f
        var columns = floor((keyWidth + preferredGap) / (dotSize + preferredGap)).toInt()
        if (columns % 2 == 0) columns--
        columns = columns.coerceAtLeast(3)
        // Fill the exact width by widening the gaps, never the square dots.
        val dotGap = ((keyWidth - columns * dotSize) / (columns - 1))
            .coerceAtLeast(0.5f * density)
        val left = matrixKeyRect.left + insetX
        val top = matrixKeyRect.top + insetY
        drawMatrixCells(canvas, left, top, dotSize, dotGap, columns)
    }

    /**
     * Port of voxtype-ui's DotMatrix: a square-dot hill. The reference is 27×6;
     * here the dot size fills the key height and the column count grows to fill
     * its width, with the capacity silhouette resampled to that count. The
     * centre columns carry the loudest dots, outer shoulders taper away, and
     * inactive dots stay at 20% so the grid is always readable.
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
        val counts = if (!ValueAnimator.areAnimatorsEnabled()) {
            if (recording) capacities else IntArray(columns) { 1 }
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
            val weight = 0.85f + 0.15f * (1f - abs(column - center) / center.coerceAtLeast(1))
            val jitter = noise(column + jitterFrame * 17) * 0.45f * level
            val count = (1f + level * (capacities[column] - 1) * weight + jitter)
                .roundToInt()
                .coerceIn(previous, capacities[column])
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

        val shiftActive = key.type == KeyType.SHIFT && shift
        val actionEnter = key.type == KeyType.ENTER && editorAction != EditorAction.RETURN
        val inset = if (isPressed) 1f * density else 0f
        val left = rect.left + inset
        val top = rect.top + inset
        val right = rect.right - inset
        val bottom = rect.bottom - inset

        keyPaint.color = when {
            actionEnter -> if (isPressed) accentPressed else accentColor
            shiftActive -> activeBg
            isPressed -> pressedBg
            key.isSpecial -> specialBg
            else -> keyBg
        }
        canvas.drawRoundRect(left, top, right, bottom, radius, radius, keyPaint)

        borderPaint.color = when {
            actionEnter -> accentColor
            shiftActive -> accentColor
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

        val drawable = if (key.icon != 0) iconFor(key.icon) else null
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
                labelPaint.textSize = rect.height() * if (key.isSpecial) 0.30f else 0.38f
                labelPaint.color = when {
                    isPressed -> accentColor
                    key.isSpecial -> mutedColor
                    else -> labelColor
                }
                val baseline = centerY - (labelPaint.descent() + labelPaint.ascent()) / 2f
                canvas.drawText(label, centerX, baseline, labelPaint)
            }
        }
    }

    /** A Gboard-style magnified label above the pressed letter. */
    private fun drawPreview(canvas: Canvas, rect: RectF, key: Key) {
        val label = if (shift) key.label.uppercase() else key.label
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

        labelPaint.textSize = (bottom - top) * 0.42f
        labelPaint.color = labelColor
        val baseline = (top + bottom) / 2f - (labelPaint.descent() + labelPaint.ascent()) / 2f
        canvas.drawText(label, left + bubbleWidth / 2f, baseline, labelPaint)
    }

    private fun keyDescription(key: Key): String = when (key.type) {
        KeyType.SPACE -> context.getString(R.string.key_space)
        KeyType.DEL -> context.getString(R.string.key_backspace)
        KeyType.SHIFT -> context.getString(if (shift) R.string.key_shift_on else R.string.key_shift)
        KeyType.ENTER -> if (editorAction != EditorAction.RETURN) {
            context.getString(editorAction.labelRes)
        } else {
            context.getString(R.string.key_enter)
        }
        KeyType.PAGE -> context.getString(
            if (showingSymbols) R.string.key_letters else R.string.key_symbols,
        )
        KeyType.MIC -> context.getString(if (recording) R.string.mic_stop else R.string.mic_start)
        KeyType.LETTER -> key.label
        KeyType.SPACER -> ""
    }

    private fun togglePage() {
        showingSymbols = !showingSymbols
        pressedKey = null
        previewKey = null
        previewRect = null
        layoutKeys(width, height)
        if (::accessibilityHelper.isInitialized) accessibilityHelper.invalidateRoot()
        invalidate()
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
        super.onDetachedFromWindow()
    }

    override fun performClick(): Boolean {
        // Keys report through Listener.onKey instead of an OnClickListener.
        return super.performClick()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (talkButtonHitRect.contains(event.x, event.y)) {
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    holdingMic = true
                    invalidate()
                    listener?.onKeyDown(MIC_KEY)
                    return true
                }
                val entry = hitEntry(event.x, event.y)
                val key = entry?.second
                pressedKey = key
                previewKey = if (key?.type == KeyType.LETTER) key else null
                previewRect = if (previewKey != null) entry?.first else null
                invalidate()
                if (key != null) {
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    listener?.onKeyDown(key)
                    // Delete is the one key that acts on press; holding repeats it.
                    if (key.type == KeyType.DEL) {
                        listener?.onKey(key)
                        startDeleteRepeat(key)
                    }
                }
                return key != null
            }
            MotionEvent.ACTION_MOVE -> {
                if (holdingMic) return true
                val entry = hitEntry(event.x, event.y)
                val key = entry?.second
                if (key != pressedKey) {
                    if (pressedKey?.type == KeyType.DEL) stopDeleteRepeat()
                    pressedKey = key
                    previewKey = if (key?.type == KeyType.LETTER) key else null
                    previewRect = if (previewKey != null) entry?.first else null
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                stopDeleteRepeat()
                previewKey = null
                previewRect = null
                if (holdingMic) {
                    holdingMic = false
                    invalidate()
                    listener?.onKeyUp(MIC_KEY)
                    return true
                }
                val key = hitEntry(event.x, event.y)?.second
                val fired = key != null && key == pressedKey
                pressedKey = null
                invalidate()
                if (fired) {
                    performClick()
                    listener?.onKeyUp(key!!)
                    when {
                        key.type == KeyType.PAGE -> togglePage()
                        key.type == KeyType.DEL -> Unit // already deleted on press
                        else -> listener?.onKey(key)
                    }
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                stopDeleteRepeat()
                previewKey = null
                previewRect = null
                val wasHoldingMic = holdingMic
                holdingMic = false
                pressedKey = null
                invalidate()
                if (wasHoldingMic) listener?.onKeyUp(MIC_KEY)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun hitEntry(x: Float, y: Float): Pair<RectF, Key>? =
        keyRects.firstOrNull { (rect, key) ->
            key.type != KeyType.SPACER && rect.contains(x, y)
        }

    private companion object {
        const val MIC_ID = 10_000
        const val DELETE_INITIAL_MS = 400L
        const val DELETE_REPEAT_MS = 55L
        const val MATRIX_ROWS = 6
        const val MATRIX_INACTIVE_OPACITY = 0.2f
        val MIC_KEY = Key(KeyType.MIC, "", 0, 1f, true)
    }
}
