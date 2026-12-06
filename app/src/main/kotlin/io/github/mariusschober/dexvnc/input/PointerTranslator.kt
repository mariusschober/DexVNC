package io.github.mariusschober.dexvnc.input

import android.view.InputDevice
import android.view.MotionEvent

/**
 * Translates mouse [MotionEvent]s into RFB pointer events. Thin Android adapter: the state machine
 * lives in [PointerCore], which is unit-tested on the JVM.
 * Specification: docs/ARCHITECTURE.md §5 "Mouse".
 */
class PointerTranslator(private val sink: PointerSink) {

    private val core = PointerCore(sink)

    /** View size in px and remote framebuffer size in px. Coordinates are scaled view→framebuffer. */
    fun setGeometry(viewWidth: Int, viewHeight: Int, fbWidth: Int, fbHeight: Int) {
        core.setGeometry(viewWidth, viewHeight, fbWidth, fbHeight)
    }

    /**
     * Feed every MotionEvent from a mouse-class source (hover, touch-with-buttons, scroll, button
     * press/release). Returns false for other sources. Returns true for every mouse-class event,
     * including ignored ones, so Android never synthesises BACK from a right click.
     */
    fun onMotionEvent(event: MotionEvent): Boolean {
        if (!isMouseClass(event)) return false
        return core.onSample(
            action = event.actionMasked,
            x = event.x,
            y = event.y,
            buttonState = event.buttonState,
            vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL),
            hScroll = event.getAxisValue(MotionEvent.AXIS_HSCROLL),
        )
    }

    /** Releases all held buttons and keys (focus lost). Idempotent. */
    fun releaseAll() {
        core.releaseAll()
    }

    private fun isMouseClass(event: MotionEvent): Boolean =
        event.isFromSource(InputDevice.SOURCE_MOUSE) ||
            event.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE) ||
            event.isFromSource(InputDevice.SOURCE_TOUCHPAD)
}
