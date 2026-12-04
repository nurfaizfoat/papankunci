package com.nurfaizfoat.scicomkeyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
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
    private val recordColor = context.getColor(R.color.mic_recording)
    private val onAccentColor = context.getColor(R.color.on_brand)
    private val borderColor = context.getColor(R.color.key_border)
    private val specialBorderColor = context.getColor(R.color.key_special_border)
    private val backgroundColor = context.getColor(R.color.keyboard_bg)
    private val toolbarBg = context.getColor(R.color.toolbar_bg)
    private val toolbarBorder = context.getColor(R.color.toolbar_border)
    private val micIdleBg = context.getColor(R.color.mic_idle_bg)
    private val micPressedBg = context.getColor(R.color.mic_pressed_bg)

    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
    }
    private val toolbarPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val toolbarBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
        color = toolbarBorder
    }
    private val micFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val levelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = recordColor
    }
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

    /** The microphone stays held even if the finger slides off the circle. */
    private var holdingMic = false
    private var repeatKey: Key? = null

    private var toolbarHeight = 0f
    private var micCenterX = 0f
    private var micCenterY = 0f
    private var micRadius = 0f
    private val micRect = RectF()
    private var micGlowShader: RadialGradient? = null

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
                if (micRect.contains(x, y)) return MIC_ID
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
                    node.setBoundsInParent(Rect().also { micRect.round(it) })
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
            "mic" -> R.drawable.ic_mic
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
        val touch = toolbarHeight
        micRadius = touch * 0.40f
        micCenterX = width - padding - touch / 2f
        micCenterY = toolbarHeight / 2f
        micRect.set(
            micCenterX - touch / 2f, micCenterY - touch / 2f,
            micCenterX + touch / 2f, micCenterY + touch / 2f,
        )
        micGlowShader = RadialGradient(
            micCenterX, micCenterY, micRadius * 3f,
            recordColor, Color.TRANSPARENT, Shader.TileMode.CLAMP,
        )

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

        if (recording) postInvalidateOnAnimation()
    }

    /** Letter labels depend on the shift state, so they are computed once. */
    private fun textFor(): (Key) -> String = { key ->
        when (key.type) {
            KeyType.LETTER -> if (shift) key.label.uppercase() else key.label
            else -> key.label
        }
    }

    private fun drawToolbar(canvas: Canvas) {
        toolbarPaint.color = toolbarBg
        canvas.drawRect(0f, 0f, width.toFloat(), toolbarHeight, toolbarPaint)
        canvas.drawLine(0f, toolbarHeight, width.toFloat(), toolbarHeight, toolbarBorderPaint)

        val hint = context.getString(
            when {
                recording -> R.string.keyboard_hint_listening
                holdToTalk -> R.string.keyboard_hint_hold
                else -> R.string.keyboard_hint_tap
            },
        )
        hintPaint.textSize = toolbarHeight * 0.30f
        hintPaint.color = if (recording) recordColor else mutedColor
        val baseline = toolbarHeight / 2f - (hintPaint.descent() + hintPaint.ascent()) / 2f
        val hintX = padding + 6f * density
        canvas.drawText(hint, hintX, baseline, hintPaint)

        if (recording) {
            drawLevelBars(canvas, hintX + hintPaint.measureText(hint) + 10f * density)
        }

        canvas.save()
        canvas.clipRect(0f, 0f, width.toFloat(), toolbarHeight)
        drawMic(canvas)
        canvas.restore()
    }

    private fun drawLevelBars(canvas: Canvas, startX: Float) {
        val barWidth = toolbarHeight * 0.07f
        val barGap = toolbarHeight * 0.07f
        val centerY = toolbarHeight / 2f
        val minHeight = toolbarHeight * 0.12f
        val maxHeight = toolbarHeight * 0.44f
        val now = SystemClock.uptimeMillis() / 160f
        for (index in 0 until 4) {
            val wave = 0.6f + 0.4f * sin(now + index * 0.9f)
            val height = (minHeight + (maxHeight - minHeight) * inputLevel * wave)
                .coerceIn(minHeight, maxHeight)
            val x = startX + index * (barWidth + barGap)
            canvas.drawRoundRect(
                x, centerY - height / 2f, x + barWidth, centerY + height / 2f,
                barWidth / 2f, barWidth / 2f, levelPaint,
            )
        }
    }

    private fun drawMic(canvas: Canvas) {
        val cx = micCenterX
        val cy = micCenterY
        val r = micRadius

        if (recording) {
            val breath = 0.5f + 0.5f * sin((SystemClock.uptimeMillis() % 1400L) / 1400f * TWO_PI)
            val scale = 0.94f + 0.12f * inputLevel + 0.05f * breath
            glowPaint.shader = micGlowShader
            glowPaint.alpha = (70 + 90 * inputLevel + 25 * breath).toInt().coerceIn(0, 255)
            canvas.save()
            canvas.scale(scale, scale, cx, cy)
            canvas.drawCircle(cx, cy, r * 3f, glowPaint)
            canvas.restore()
            micFillPaint.color = recordColor
            canvas.drawCircle(cx, cy, r, micFillPaint)
        } else {
            micFillPaint.color = if (holdingMic) micPressedBg else micIdleBg
            canvas.drawCircle(cx, cy, r, micFillPaint)
        }

        val drawable = iconFor(R.drawable.ic_mic) ?: return
        val half = (r * 0.55f).roundToInt()
        val ix = cx.roundToInt()
        val iy = cy.roundToInt()
        drawable.setBounds(ix - half, iy - half, ix + half, iy + half)
        drawable.setTint(if (recording) onAccentColor else accentColor)
        drawable.draw(canvas)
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
                if (micRect.contains(event.x, event.y)) {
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
        const val TWO_PI = 6.2831855f
        const val MIC_ID = 10_000
        const val DELETE_INITIAL_MS = 400L
        const val DELETE_REPEAT_MS = 55L
        val MIC_KEY = Key(KeyType.MIC, "", 0, 1f, true)
    }
}
