package io.github.mariusschober.dexvnc.input

import android.view.MotionEvent
import kotlin.math.abs
import kotlin.math.floor

/**
 * Pure mouse state machine: samples in, RFB pointer events and XF86 back/forward keysyms out.
 * Only MotionEvent constants (compile-time Ints) are used, so every rule is unit-tested on the JVM.
 * Specification: docs/ARCHITECTURE.md §3 (buttonMask bits) and §5 (Mouse).
 */
internal class PointerCore(private val sink: PointerSink) {

    private var viewWidth = 0
    private var viewHeight = 0
    private var fbWidth = 0
    private var fbHeight = 0

    /** Last pointer state sent. Used for dedupe; a wheel pair leaves it at (x, y, mask). */
    private var sentAny = false
    private var lastX = 0
    private var lastY = 0
    private var lastMask = 0

    private var backDown = false
    private var forwardDown = false

    private val vWheel = ScrollAccumulator()
    private val hWheel = ScrollAccumulator()

    /**
     * View and framebuffer sizes in px. While any of them is <= 0, samples are consumed but nothing is sent
     * (a cancel still releases whatever was held).
     */
    fun setGeometry(viewWidth: Int, viewHeight: Int, fbWidth: Int, fbHeight: Int) {
        this.viewWidth = viewWidth
        this.viewHeight = viewHeight
        this.fbWidth = fbWidth
        this.fbHeight = fbHeight
    }

    /**
     * Processes one mouse sample: the latest position, button state, and wheel deltas of a
     * MotionEvent. Historical samples are not used. Returns true: the sample is consumed.
     */
    fun onSample(action: Int, x: Float, y: Float, buttonState: Int, vScroll: Float, hScroll: Float): Boolean {
        if (action == MotionEvent.ACTION_CANCEL) {
            releaseAll()
            return true
        }
        if (!geometryValid()) return true
        when (action) {
            MotionEvent.ACTION_SCROLL -> onWheel(x, y, buttonState, vScroll, hScroll)
            // ACTION_UP means the primary pointer was lifted. Drop its bit even if the reported
            // state is stale, so the release always reaches the server.
            MotionEvent.ACTION_UP -> movePointer(x, y, buttonMask(buttonState) and RFB_LEFT.inv())
            MotionEvent.ACTION_HOVER_MOVE,
            MotionEvent.ACTION_HOVER_ENTER,
            MotionEvent.ACTION_MOVE,
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_BUTTON_PRESS,
            MotionEvent.ACTION_BUTTON_RELEASE -> movePointer(x, y, buttonMask(buttonState))
            else -> Unit // HOVER_EXIT and unknown actions: consumed, nothing to send
        }
        syncNavigationKeys(buttonState)
        return true
    }

    /** Releases the pointer button and back/forward keys still held. Idempotent. */
    fun releaseAll() {
        if (lastMask != 0) send(lastX, lastY, 0)
        if (backDown) {
            backDown = false
            sink.sendKeysym(KEYSYM_BACK, false)
        }
        if (forwardDown) {
            forwardDown = false
            sink.sendKeysym(KEYSYM_FORWARD, false)
        }
        vWheel.reset()
        hWheel.reset()
    }

    private fun geometryValid(): Boolean = viewWidth > 0 && viewHeight > 0 && fbWidth > 0 && fbHeight > 0

    private fun movePointer(x: Float, y: Float, mask: Int) {
        val fx = toFramebuffer(x, viewWidth, fbWidth)
        val fy = toFramebuffer(y, viewHeight, fbHeight)
        if (sentAny && fx == lastX && fy == lastY && mask == lastMask) return
        send(fx, fy, mask)
    }

    private fun send(x: Int, y: Int, mask: Int) {
        sink.sendPointer(x, y, mask)
        sentAny = true
        lastX = x
        lastY = y
        lastMask = mask
    }

    /**
     * Each whole wheel step is a press+release pair of the wheel bit. Vertical steps go first, then
     * horizontal. The pairs leave the dedupe state at (x, y, mask), as if they were a normal update.
     *
     * Sign, from the MotionEvent.AXIS_VSCROLL / AXIS_HSCROLL docs: VSCROLL > 0 scrolls the viewport
     * up (RFB button 4 = bit 3), HSCROLL > 0 scrolls it right (RFB button 7 = bit 6).
     */
    private fun onWheel(x: Float, y: Float, buttonState: Int, vScroll: Float, hScroll: Float) {
        val fx = toFramebuffer(x, viewWidth, fbWidth)
        val fy = toFramebuffer(y, viewHeight, fbHeight)
        val mask = buttonMask(buttonState)
        val v = vWheel.add(vScroll) // > 0 = up
        val h = hWheel.add(hScroll) // > 0 = right
        if (v == 0 && h == 0) return
        repeat(abs(v)) { wheelStep(fx, fy, mask, if (v > 0) RFB_WHEEL_UP else RFB_WHEEL_DOWN) }
        repeat(abs(h)) { wheelStep(fx, fy, mask, if (h > 0) RFB_WHEEL_RIGHT else RFB_WHEEL_LEFT) }
        sentAny = true
        lastX = fx
        lastY = fy
        lastMask = mask
    }

    private fun wheelStep(x: Int, y: Int, mask: Int, wheelBit: Int) {
        sink.sendPointer(x, y, mask or wheelBit)
        sink.sendPointer(x, y, mask)
    }

    /** Back/forward are keysyms, not RFB buttons. Send one down on press and one up on release. */
    private fun syncNavigationKeys(buttonState: Int) {
        val back = (buttonState and MotionEvent.BUTTON_BACK) != 0
        if (back != backDown) {
            backDown = back
            sink.sendKeysym(KEYSYM_BACK, back)
        }
        val forward = (buttonState and MotionEvent.BUTTON_FORWARD) != 0
        if (forward != forwardDown) {
            forwardDown = forward
            sink.sendKeysym(KEYSYM_FORWARD, forward)
        }
    }

    companion object {
        /** RFB buttonMask bits (ARCHITECTURE §3). */
        const val RFB_LEFT = 1
        const val RFB_MIDDLE = 2
        const val RFB_RIGHT = 4
        const val RFB_WHEEL_UP = 8
        const val RFB_WHEEL_DOWN = 16
        const val RFB_WHEEL_LEFT = 32
        const val RFB_WHEEL_RIGHT = 64

        /** XF86 keysyms for the mouse back/forward buttons. Xvnc 1.13 has no extended buttons. */
        const val KEYSYM_BACK = 0x1008FF26
        const val KEYSYM_FORWARD = 0x1008FF27

        /** Android button state to RFB mask. Stylus buttons count as primary and secondary. */
        internal fun buttonMask(buttonState: Int): Int {
            var mask = 0
            if ((buttonState and (MotionEvent.BUTTON_PRIMARY or MotionEvent.BUTTON_STYLUS_PRIMARY)) != 0) {
                mask = mask or RFB_LEFT
            }
            if ((buttonState and MotionEvent.BUTTON_TERTIARY) != 0) mask = mask or RFB_MIDDLE
            if ((buttonState and (MotionEvent.BUTTON_SECONDARY or MotionEvent.BUTTON_STYLUS_SECONDARY)) != 0) {
                mask = mask or RFB_RIGHT
            }
            return mask
        }

        /**
         * View coordinate to framebuffer pixel: floor(v * fbSize / viewSize), clamped to the framebuffer.
         * Precondition: viewSize > 0 and fbSize > 0.
         */
        internal fun toFramebuffer(v: Float, viewSize: Int, fbSize: Int): Int {
            val scaled = floor(v.toDouble() * fbSize / viewSize)
            return scaled.coerceIn(0.0, (fbSize - 1).toDouble()).toInt()
        }
    }
}
