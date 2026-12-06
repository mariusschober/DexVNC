package io.github.mariusschober.dexvnc.input

import android.content.Context
import android.view.PointerIcon

/** Builds system pointer icons from the remote cursor. OWNER: pointer agent (STUB). */
object CursorIcons {
    /**
     * @param argb non-premultiplied ARGB_8888 pixels (row-major, width*height), or null for a hidden cursor.
     * @return a PointerIcon showing exactly that cursor with its hotspot, or TYPE_NULL when hidden/empty.
     */
    fun create(context: Context, argb: IntArray?, width: Int, height: Int, hotX: Int, hotY: Int): PointerIcon =
        PointerIcon.getSystemIcon(context, PointerIcon.TYPE_ARROW)
}
