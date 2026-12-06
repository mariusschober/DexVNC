package io.github.mariusschober.dexvnc.input

import android.content.Context
import android.graphics.Bitmap
import android.view.PointerIcon

/**
 * Builds system pointer icons from the remote cursor. The icon is the remote cursor pixel for
 * pixel: the remote desktop is shown 1:1, so the cursor is never scaled.
 * Specification: docs/ARCHITECTURE.md §5 "Mouse" (Cursor).
 */
object CursorIcons {

    private const val CACHE_ENTRIES = 8

    /**
     * The server re-sends the same cursor often (hovering a text field), so recent icons are kept
     * in an access-ordered LRU. Only the main thread uses it, but access is still synchronised.
     */
    private val cache = object : LinkedHashMap<CursorKey, PointerIcon>(CACHE_ENTRIES * 2, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CursorKey, PointerIcon>?): Boolean =
            size > CACHE_ENTRIES
    }

    /**
     * @param argb non-premultiplied ARGB_8888 pixels (row-major, width*height), or null for a hidden cursor.
     * @return a PointerIcon showing exactly that cursor with its hotspot, or TYPE_NULL when hidden/empty.
     */
    fun create(context: Context, argb: IntArray?, width: Int, height: Int, hotX: Int, hotY: Int): PointerIcon {
        if (argb == null || CursorPixels.isHidden(argb, width, height)) return hidden(context)
        val hx = CursorPixels.clampHotspot(hotX, width)
        val hy = CursorPixels.clampHotspot(hotY, height)
        val key = CursorKey(width, height, hx, hy, CursorPixels.contentHash(argb, width, height))
        synchronized(cache) { cache[key] }?.let { return it }

        // createBitmap(int[]) takes non-premultiplied colours and premultiplies them itself.
        val bitmap = Bitmap.createBitmap(argb, width, height, Bitmap.Config.ARGB_8888)
        // DENSITY_NONE: the bitmap carries no density, so it is drawn at its pixel size and never density-scaled.
        bitmap.setDensity(Bitmap.DENSITY_NONE)
        val icon = PointerIcon.create(bitmap, hx.toFloat(), hy.toFloat())
        synchronized(cache) { cache[key] = icon }
        return icon
    }

    private fun hidden(context: Context): PointerIcon = PointerIcon.getSystemIcon(context, PointerIcon.TYPE_NULL)
}
