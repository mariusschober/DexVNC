package io.github.mariusschober.dexvnc.input

import kotlin.math.ceil
import kotlin.math.floor

/**
 * Turns the fractional wheel deltas of one axis (MotionEvent.AXIS_VSCROLL or AXIS_HSCROLL, which
 * hi-res wheels report in fractions such as 0.25) into whole wheel steps. Pure, no Android types.
 *
 * Sign: positive = up (VSCROLL) or right (HSCROLL), as documented by MotionEvent. The returned
 * steps keep that sign.
 */
internal class ScrollAccumulator(private val maxStepsPerEvent: Int = MAX_STEPS_PER_EVENT) {

    /** Fraction not yet turned into a step. Always inside (-1, 1) once a call returns. */
    private var residue = 0.0

    /**
     * Adds one event's delta and returns the whole steps to emit now, signed. The magnitude is at
     * most [maxStepsPerEvent]; steps beyond that cap are discarded, not carried over.
     */
    fun add(delta: Float): Int {
        if (!delta.isFinite() || delta == 0f) return 0
        // Clamp absurd values: the platform normalises the axis to [-1, 1], and this keeps the
        // residue arithmetic far away from Int overflow.
        val d = delta.toDouble().coerceIn(-MAX_DELTA, MAX_DELTA)
        // Reversing direction drops the leftover fraction, so the new direction responds at once.
        if ((residue > 0 && d < 0) || (residue < 0 && d > 0)) residue = 0.0
        residue += d
        val whole = if (residue >= 0) floor(residue + EPSILON).toInt() else ceil(residue - EPSILON).toInt()
        residue -= whole
        return whole.coerceIn(-maxStepsPerEvent, maxStepsPerEvent)
    }

    /** Drops any leftover fraction (focus lost, release all). */
    fun reset() {
        residue = 0.0
    }

    companion object {
        const val MAX_STEPS_PER_EVENT = 10

        private const val MAX_DELTA = 1000.0

        /** Absorbs float rounding, so ten deltas of 0.7f yield their seventh step on the tenth event. */
        private const val EPSILON = 1e-6
    }
}
