package io.github.mariusschober.dexvnc.ui.design

import android.content.Context
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import io.github.mariusschober.dexvnc.R

/** A keyboard hint: the keys pressed together, and what they do. */
data class KeyHint(val keys: List<String>, val label: CharSequence) {
    constructor(key: String, label: CharSequence) : this(listOf(key), label)
}

/**
 * Renders shortcut hints as keycaps followed by a short label: `[Ctrl] [N] Add a computer`.
 * Every screen shows its shortcuts this way, so a keyboard user learns them by looking once.
 */
object KeyHints {

    /** Replaces the children of [row], a horizontal LinearLayout, with [hints]. */
    fun render(row: LinearLayout, hints: List<KeyHint>) {
        row.removeAllViews()
        val context = row.context
        hints.forEachIndexed { index, hint ->
            val group = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            hint.keys.forEachIndexed { k, key ->
                group.addView(keycap(context, key), margins(start = if (k > 0) dp(context, 3) else 0))
            }
            val label = TextView(context).apply {
                setTextAppearance(R.style.TextAppearance_DexVNC_Help)
                text = hint.label
                maxLines = 1
            }
            group.addView(label, margins(start = dp(context, 7)))
            row.addView(group, margins(start = if (index > 0) dp(context, 22) else 0))
        }
        // Screen readers get one sentence per hint instead of separate key and label views.
        row.contentDescription = hints.joinToString(", ") { "${it.keys.joinToString("+")}: ${it.label}" }
    }

    /** One key, styled as a keycap. */
    fun keycap(context: Context, key: String): TextView =
        TextView(context, null, 0, R.style.Widget_DexVNC_Keycap).apply { text = key }

    private fun margins(start: Int) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT,
        LinearLayout.LayoutParams.WRAP_CONTENT,
    ).apply { marginStart = start }

    private fun dp(context: Context, value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        context.resources.displayMetrics,
    ).toInt()
}
