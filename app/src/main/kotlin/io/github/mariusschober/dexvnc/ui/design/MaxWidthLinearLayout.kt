package io.github.mariusschober.dexvnc.ui.design

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.LinearLayout
import io.github.mariusschober.dexvnc.R

/**
 * A LinearLayout that never grows wider than `app:columnMaxWidth`. DeX windows can be 2000 dp wide:
 * forms and text read best in a column, so screens center one of these instead of stretching.
 */
class MaxWidthLinearLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {

    private val maxWidth: Int

    init {
        val a = context.obtainStyledAttributes(attrs, R.styleable.MaxWidthLinearLayout)
        maxWidth = a.getDimensionPixelSize(R.styleable.MaxWidthLinearLayout_columnMaxWidth, Int.MAX_VALUE)
        a.recycle()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val size = View.MeasureSpec.getSize(widthMeasureSpec)
        val mode = View.MeasureSpec.getMode(widthMeasureSpec)
        val capped = if (mode != View.MeasureSpec.UNSPECIFIED && size > maxWidth) {
            View.MeasureSpec.makeMeasureSpec(maxWidth, View.MeasureSpec.EXACTLY)
        } else {
            widthMeasureSpec
        }
        super.onMeasure(capped, heightMeasureSpec)
    }
}
