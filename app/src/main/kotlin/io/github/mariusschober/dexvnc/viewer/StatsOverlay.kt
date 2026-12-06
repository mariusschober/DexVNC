package io.github.mariusschober.dexvnc.viewer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import kotlin.math.max

/**
 * Small translucent performance HUD in the top-right corner, updated about once a second.
 *
 * Text is drawn directly in [onDraw]: no child views, no layout passes. The view never takes input.
 * It is not clickable or focusable and handles no touch or hover events, so they fall through to the
 * desktop view underneath.
 */
class StatsOverlay @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    private val margin = dp(8f)
    private val padX = dp(8f)
    private val padY = dp(5f)
    private val corner = dp(8f)
    private val lineGap = dp(2f)
    private val shadowRadius = dp(2f)
    private val shadowDy = dp(1f)
    private val backgroundColor = Color.argb(0xB3, 0, 0, 0)
    private val shadowColor = Color.argb(0xCC, 0, 0, 0)

    /** The one Paint: first the background fill, then the text. Configured once, never reallocated. */
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = sp(12f)
    }

    /** Reused for the background, so onDraw allocates nothing. */
    private val box = RectF()

    private var lines: List<String> = emptyList()
    private var textWidth = 0f
    private var lineHeight = 0f
    private var ascent = 0f

    init {
        isClickable = false
        isFocusable = false
        isFocusableInTouchMode = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        // A plain View skips onDraw unless it asks for it.
        setWillNotDraw(false)
    }

    /** @param stats array indexed by NativeSession.STAT_* constants. Redraws only when the text changed. */
    fun update(stats: FloatArray, captureMode: String) {
        val next = StatsFormatter.format(stats, captureMode)
        if (next == lines) return
        lines = next
        measureText()
        invalidate()
    }

    private fun measureText() {
        val metrics = paint.fontMetrics
        ascent = -metrics.ascent
        lineHeight = metrics.descent - metrics.ascent + lineGap
        textWidth = 0f
        for (line in lines) textWidth = max(textWidth, paint.measureText(line))
    }

    override fun onDraw(canvas: Canvas) {
        if (lines.isEmpty()) return
        val right = width - margin
        val top = margin
        val boxHeight = 2 * padY + lineHeight * lines.size - lineGap
        box.set(right - (textWidth + 2 * padX), top, right, top + boxHeight)

        paint.clearShadowLayer()
        paint.style = Paint.Style.FILL
        paint.color = backgroundColor
        canvas.drawRoundRect(box, corner, corner, paint)

        paint.color = Color.WHITE
        paint.setShadowLayer(shadowRadius, 0f, shadowDy, shadowColor)
        var baseline = top + padY + ascent
        for (line in lines) {
            canvas.drawText(line, box.left + padX, baseline, paint)
            baseline += lineHeight
        }
    }

    private fun dp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics)

    private fun sp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics)
}
