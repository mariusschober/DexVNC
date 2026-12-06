package io.github.mariusschober.dexvnc.viewer

import android.content.Context
import android.util.AttributeSet
import android.view.View

/**
 * Small translucent performance HUD in the top-right corner. Draws text directly in onDraw
 * (no child views, no layout passes); updated ~1 Hz. OWNER: overlay/menu agent (STUB).
 */
class StatsOverlay @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    /** @param stats array indexed by NativeSession.STAT_* constants. */
    fun update(stats: FloatArray, captureMode: String) {}
}
