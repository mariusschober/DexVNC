package io.github.mariusschober.dexvnc.input

import org.junit.Assert.assertEquals
import org.junit.Test

class ScrollAccumulatorTest {

    @Test
    fun aWholeStepComesOnlyOnceTheFractionsAddUp() {
        val acc = ScrollAccumulator()
        assertEquals(listOf(0, 0, 0, 1), List(4) { acc.add(0.25f) })
    }

    @Test
    fun wholeStepsKeepTheirSign() {
        val acc = ScrollAccumulator()
        assertEquals(-1, acc.add(-1f))
        assertEquals(-2, acc.add(-2f))
    }

    @Test
    fun reversingDirectionDropsTheLeftoverFraction() {
        val acc = ScrollAccumulator()
        assertEquals(0, acc.add(0.75f))
        // Without the reset, 0.75 - 1.0 = -0.25 would give no step at all.
        assertEquals(-1, acc.add(-1f))
    }

    @Test
    fun oneEventIsCappedAtTenStepsAndTheExcessIsDropped() {
        val acc = ScrollAccumulator()
        assertEquals(10, acc.add(25f))
        assertEquals(0, acc.add(0f))
        assertEquals(1, acc.add(1f)) // the other 15 steps are not replayed later
    }

    @Test
    fun negativeEventsAreCappedToo() {
        assertEquals(-10, ScrollAccumulator().add(-25f))
    }

    @Test
    fun floatRoundingDoesNotCostAStep() {
        val acc = ScrollAccumulator()
        // Ten deltas of 0.7f add up to 7.0; the float error stays below the epsilon, so all 7 steps come out.
        assertEquals(7, List(10) { acc.add(0.7f) }.sum())
    }

    @Test
    fun zeroNonFiniteAndHugeDeltasAreHandledSafely() {
        val acc = ScrollAccumulator()
        assertEquals(0, acc.add(0f))
        assertEquals(0, acc.add(Float.NaN))
        assertEquals(0, acc.add(Float.POSITIVE_INFINITY))
        assertEquals(10, acc.add(Float.MAX_VALUE)) // clamped to 1000, then capped to 10
        assertEquals(1, acc.add(1f)) // nothing was left stuck in the accumulator
    }

    @Test
    fun resetDropsTheFraction() {
        val acc = ScrollAccumulator()
        assertEquals(0, acc.add(0.5f))
        acc.reset()
        assertEquals(0, acc.add(0.5f))
        assertEquals(1, acc.add(0.5f))
    }
}
