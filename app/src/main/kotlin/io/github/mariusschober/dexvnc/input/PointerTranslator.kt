package io.github.mariusschober.dexvnc.input

import android.view.MotionEvent

/**
 * Translates mouse [MotionEvent]s into RFB pointer events.
 * Specification: docs/ARCHITECTURE.md §5 "Mouse". OWNER: pointer agent (STUB).
 */
class PointerTranslator(private val sink: PointerSink) {

    /** View size in px and remote framebuffer size in px. Coordinates are scaled view→framebuffer. */
    fun setGeometry(viewWidth: Int, viewHeight: Int, fbWidth: Int, fbHeight: Int) {}

    /** Feed every MotionEvent from a mouse-class source (hover, touch-with-buttons, scroll, button press/release). */
    fun onMotionEvent(event: MotionEvent): Boolean = false

    /** Releases all held buttons (focus lost). */
    fun releaseAll() {}
}
