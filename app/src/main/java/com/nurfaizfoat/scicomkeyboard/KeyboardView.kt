package com.nurfaizfoat.scicomkeyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import org.xmlpull.v1.XmlPullParser
import kotlin.math.roundToInt

/**
 * A small, dependency-free keyboard: rows come from res/xml/keyboard_layout.xml,
 * keys are drawn with a single Paint pass and hit-tested on touch.
 */
class KeyboardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    enum class KeyType { LETTER, SPACE, DEL, SHIFT, ENTER, MIC }

    data class Key(
        val type: KeyType,
        val label: String,
        val icon: Int,
        val weight: Float,
        val isSpecial: Boolean,
    )

    interface Listener {
        /** Fired on release for every key that is not held for a gesture. */
        fun onKey(key: Key)

        /** Fired when a key goes down; the microphone uses it to start capture. */
        fun onKeyDown(key: Key) {}

        /** Fired when a held key is released or the gesture is cancelled. */
        fun onKeyUp(key: Key) {}
    }

    var listener: Listener? = null

    /** Caps-lock style state for the letter keys. */
    var shift = false
        set(value) {
            field = value
            invalidate()
        }

    /** True while the microphone is capturing, which recolours the mic key. */
    var recording = false
        set(value) {
            field = value
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private val radius = 7f * density
    private val gap = 3.5f * density
    private val padding = 3f * density
    private val minRowHeight = 44f * density

    private val keyBg = context.getColor(R.color.key_bg)
    private val specialBg = context.getColor(R.color.key_special_bg)
    private val pressedBg = context.getColor(R.color.key_pressed)
    private val labelColor = context.getColor(R.color.key_text)
    private val mutedColor = context.getColor(R.color.key_text_muted)
    private val recordingColor = context.getColor(R.color.mic_recording)

    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
    }
    private val icons = mutableMapOf<Int, Drawable?>()

    private var rows: List<List<Key>> = emptyList()
    private var keyRects: List<Pair<RectF, Key>> = emptyList()
    private var pressedKey: Key? = null

    /** The microphone stays held even if the finger slides off the key. */
    private var holdingMic = false

    init {
        loadLayout()
    }

    private fun loadLayout() {
        val parser = resources.getXml(R.xml.keyboard_layout)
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
        rows = parsed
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
        return Key(type, label, icon, weight, type != KeyType.LETTER)
    }

    private fun iconFor(resId: Int): Drawable? = icons.getOrPut(resId) {
        context.getDrawable(resId)?.mutate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val desired = (minRowHeight * rows.size).roundToInt() + (2 * padding).roundToInt()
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
        val rowHeight = height.toFloat() / rows.size
        val laid = mutableListOf<Pair<RectF, Key>>()
        rows.forEachIndexed { rowIndex, row ->
            val totalWeight = row.sumOf { it.weight.toDouble() }.toFloat()
            val usable = width - (2 * padding) - (gap * (row.size - 1))
            var x = padding
            val top = padding + rowIndex * rowHeight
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
        canvas.drawColor(context.getColor(R.color.keyboard_bg))
        val text = textFor()
        for ((rect, key) in keyRects) {
            drawKey(canvas, rect, key, key == pressedKey, text)
        }
    }

    /** Letter labels depend on the shift state, so they are computed once. */
    private fun textFor(): (Key) -> String = { key ->
        when (key.type) {
            KeyType.LETTER -> if (shift) key.label.uppercase() else key.label
            else -> key.label
        }
    }

    private fun drawKey(canvas: Canvas, rect: RectF, key: Key, isPressed: Boolean, text: (Key) -> String) {
        val micActive = key.type == KeyType.MIC && recording
        keyPaint.color = when {
            micActive -> recordingColor
            isPressed -> pressedBg
            key.isSpecial -> specialBg
            else -> keyBg
        }
        canvas.drawRoundRect(rect, radius, radius, keyPaint)

        val centerX = rect.centerX()
        val centerY = rect.centerY()
        val drawable = if (key.icon != 0) iconFor(key.icon) else null
        if (drawable != null) {
            val half = (rect.height() * 0.44f).roundToInt() / 2
            val cx = centerX.roundToInt()
            val cy = centerY.roundToInt()
            drawable.setBounds(cx - half, cy - half, cx + half, cy + half)
            drawable.setTint(if (micActive) labelColor else if (key.isSpecial) mutedColor else labelColor)
            drawable.draw(canvas)
        } else {
            val label = text(key)
            if (label.isNotEmpty()) {
                labelPaint.textSize = rect.height() * if (key.type == KeyType.SPACE) 0.28f else 0.36f
                labelPaint.color = if (key.isSpecial) mutedColor else labelColor
                val baseline = centerY - (labelPaint.descent() + labelPaint.ascent()) / 2f
                canvas.drawText(label, centerX, baseline, labelPaint)
            }
        }
    }

    override fun performClick(): Boolean {
        // Keys report through Listener.onKey instead of an OnClickListener.
        return super.performClick()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val key = hit(event.x, event.y)
                pressedKey = key
                holdingMic = key?.type == KeyType.MIC
                invalidate()
                if (key != null) listener?.onKeyDown(key)
                return key != null
            }
            MotionEvent.ACTION_MOVE -> {
                if (holdingMic) return true
                val key = hit(event.x, event.y)
                if (key != pressedKey) {
                    pressedKey = key
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                val held = pressedKey
                if (holdingMic) {
                    holdingMic = false
                    pressedKey = null
                    invalidate()
                    if (held != null) listener?.onKeyUp(held)
                    return true
                }
                val key = hit(event.x, event.y)
                val fired = key != null && key == pressedKey
                pressedKey = null
                invalidate()
                if (fired) {
                    performClick()
                    listener?.onKeyUp(key!!)
                    listener?.onKey(key)
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                val held = pressedKey
                val wasHoldingMic = holdingMic
                holdingMic = false
                pressedKey = null
                invalidate()
                if (wasHoldingMic && held != null) listener?.onKeyUp(held)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun hit(x: Float, y: Float): Key? = keyRects.firstOrNull { (rect, _) ->
        rect.contains(x, y)
    }?.second
}
