package io.github.mariusschober.dexvnc.input

import android.view.MotionEvent.ACTION_BUTTON_PRESS
import android.view.MotionEvent.ACTION_BUTTON_RELEASE
import android.view.MotionEvent.ACTION_CANCEL
import android.view.MotionEvent.ACTION_DOWN
import android.view.MotionEvent.ACTION_HOVER_ENTER
import android.view.MotionEvent.ACTION_HOVER_EXIT
import android.view.MotionEvent.ACTION_HOVER_MOVE
import android.view.MotionEvent.ACTION_MOVE
import android.view.MotionEvent.ACTION_OUTSIDE
import android.view.MotionEvent.ACTION_SCROLL
import android.view.MotionEvent.ACTION_UP
import android.view.MotionEvent.BUTTON_BACK
import android.view.MotionEvent.BUTTON_FORWARD
import android.view.MotionEvent.BUTTON_PRIMARY
import android.view.MotionEvent.BUTTON_SECONDARY
import android.view.MotionEvent.BUTTON_STYLUS_PRIMARY
import android.view.MotionEvent.BUTTON_STYLUS_SECONDARY
import android.view.MotionEvent.BUTTON_TERTIARY
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PointerCoreTest {

    /** One call the server would receive, in order. */
    private sealed interface Call {
        data class Pointer(val x: Int, val y: Int, val mask: Int) : Call
        data class Key(val keysym: Int, val down: Boolean) : Call
    }

    private class FakeSink : PointerSink {
        private val calls = mutableListOf<Call>()

        override fun sendPointer(x: Int, y: Int, buttonMask: Int) {
            calls += Call.Pointer(x, y, buttonMask)
        }

        override fun sendKeysym(keysym: Int, down: Boolean) {
            calls += Call.Key(keysym, down)
        }

        fun size(): Int = calls.size

        fun since(index: Int): List<Call> = calls.subList(index, calls.size).toList()

        /** Returns everything recorded so far and clears the record. */
        fun flush(): List<Call> = calls.toList().also { calls.clear() }
    }

    private lateinit var sink: FakeSink
    private lateinit var core: PointerCore

    private val back = PointerCore.KEYSYM_BACK
    private val forward = PointerCore.KEYSYM_FORWARD

    @Before
    fun setUp() {
        sink = FakeSink()
        core = PointerCore(sink)
        core.setGeometry(800, 600, 800, 600) // 1:1 unless a test says otherwise
    }

    /** Sends one sample, asserts it is consumed, and returns what the server received from it. */
    private fun sample(
        action: Int,
        x: Float = 10f,
        y: Float = 10f,
        buttons: Int = 0,
        vScroll: Float = 0f,
        hScroll: Float = 0f,
    ): List<Call> {
        val before = sink.size()
        assertTrue("mouse samples are always consumed", core.onSample(action, x, y, buttons, vScroll, hScroll))
        return sink.since(before)
    }

    /** Calls the core's releaseAll and returns only what that call sent. */
    private fun release(): List<Call> {
        val before = sink.size()
        core.releaseAll()
        return sink.since(before)
    }

    private fun ptr(x: Int, y: Int, mask: Int): Call = Call.Pointer(x, y, mask)

    private fun key(keysym: Int, down: Boolean): Call = Call.Key(keysym, down)

    @Test
    fun keysymsMatchTheXF86Values() {
        assertEquals(0x1008FF26, PointerCore.KEYSYM_BACK)
        assertEquals(0x1008FF27, PointerCore.KEYSYM_FORWARD)
    }

    @Test
    fun scalesViewToFramebufferAndClampsToTheEdges() {
        core.setGeometry(1000, 500, 2000, 1000)
        assertEquals(listOf(ptr(1999, 999, 0)), sample(ACTION_MOVE, x = 999.9f, y = 499.9f))
        assertEquals(listOf(ptr(0, 0, 0)), sample(ACTION_MOVE, x = -5f, y = -0.5f))
        assertEquals(listOf(ptr(1999, 0, 0)), sample(ACTION_MOVE, x = 1000f, y = 0f))
    }

    @Test
    fun floorsFractionalCoordinatesInsteadOfRounding() {
        core.setGeometry(3, 3, 2, 2)
        // 1.4 * 2 / 3 = 0.93 -> 0 (rounding would give 1); 1.5 * 2 / 3 = 1.0 -> 1
        assertEquals(listOf(ptr(0, 1, 0)), sample(ACTION_MOVE, x = 1.4f, y = 1.5f))
        // 2.99 * 2 / 3 = 1.99 -> 1; 0.1 * 2 / 3 -> 0
        assertEquals(listOf(ptr(1, 0, 0)), sample(ACTION_MOVE, x = 2.99f, y = 0.1f))
    }

    @Test
    fun downAndButtonPressForTheSameClickSendOnce() {
        assertEquals(listOf(ptr(100, 100, 1)), sample(ACTION_DOWN, 100f, 100f, BUTTON_PRIMARY))
        assertEquals(emptyList<Call>(), sample(ACTION_BUTTON_PRESS, 100f, 100f, BUTTON_PRIMARY))
        assertEquals(listOf(ptr(100, 100, 0)), sample(ACTION_UP, 100f, 100f, 0))
        assertEquals(emptyList<Call>(), sample(ACTION_BUTTON_RELEASE, 100f, 100f, 0))
    }

    @Test
    fun buttonsMapToRfbMasks() {
        assertEquals(listOf(ptr(1, 0, 1)), sample(ACTION_BUTTON_PRESS, 1f, 0f, BUTTON_PRIMARY)) // left = bit 0
        assertEquals(listOf(ptr(2, 0, 2)), sample(ACTION_BUTTON_PRESS, 2f, 0f, BUTTON_TERTIARY)) // middle = bit 1
        assertEquals(listOf(ptr(3, 0, 4)), sample(ACTION_BUTTON_PRESS, 3f, 0f, BUTTON_SECONDARY)) // right = bit 2
        assertEquals(listOf(ptr(4, 0, 5)), sample(ACTION_MOVE, 4f, 0f, BUTTON_PRIMARY or BUTTON_SECONDARY))
        assertEquals(listOf(ptr(5, 0, 1)), sample(ACTION_MOVE, 5f, 0f, BUTTON_STYLUS_PRIMARY))
        assertEquals(listOf(ptr(6, 0, 4)), sample(ACTION_MOVE, 6f, 0f, BUTTON_STYLUS_SECONDARY))
    }

    @Test
    fun dragSendsMovesWhilePrimaryIsHeldAndReleasesOnUp() {
        assertEquals(listOf(ptr(0, 0, 1)), sample(ACTION_DOWN, 0f, 0f, BUTTON_PRIMARY))
        assertEquals(listOf(ptr(5, 5, 1)), sample(ACTION_MOVE, 5f, 5f, BUTTON_PRIMARY))
        assertEquals(emptyList<Call>(), sample(ACTION_MOVE, 5f, 5f, BUTTON_PRIMARY)) // same spot: deduped
        assertEquals(listOf(ptr(7, 7, 0)), sample(ACTION_UP, 7f, 7f, 0))
    }

    @Test
    fun upReleasesPrimaryEvenIfTheReportedStateStillHasIt() {
        assertEquals(listOf(ptr(10, 10, 1)), sample(ACTION_DOWN, 10f, 10f, BUTTON_PRIMARY))
        assertEquals(listOf(ptr(10, 10, 0)), sample(ACTION_UP, 10f, 10f, BUTTON_PRIMARY))
    }

    @Test
    fun upKeepsOtherButtonsThatAreStillDown() {
        assertEquals(listOf(ptr(10, 10, 5)), sample(ACTION_DOWN, 10f, 10f, BUTTON_PRIMARY or BUTTON_SECONDARY))
        assertEquals(listOf(ptr(10, 10, 4)), sample(ACTION_UP, 10f, 10f, BUTTON_SECONDARY))
    }

    @Test
    fun wheelUpOneStepIsAPressAndReleasePair() {
        assertEquals(listOf(ptr(10, 10, 8), ptr(10, 10, 0)), sample(ACTION_SCROLL, vScroll = 1f))
    }

    @Test
    fun wheelDownAndHorizontalStepsUseTheirOwnBits() {
        assertEquals(listOf(ptr(10, 10, 16), ptr(10, 10, 0)), sample(ACTION_SCROLL, vScroll = -1f)) // down
        assertEquals(listOf(ptr(10, 10, 64), ptr(10, 10, 0)), sample(ACTION_SCROLL, hScroll = 1f)) // right
        assertEquals(listOf(ptr(10, 10, 32), ptr(10, 10, 0)), sample(ACTION_SCROLL, hScroll = -1f)) // left
    }

    @Test
    fun verticalStepsComeBeforeHorizontalSteps() {
        assertEquals(
            listOf(ptr(10, 10, 8), ptr(10, 10, 0), ptr(10, 10, 64), ptr(10, 10, 0)),
            sample(ACTION_SCROLL, vScroll = 1f, hScroll = 1f),
        )
    }

    @Test
    fun hiResWheelEmitsOnePairOnTheFourthQuarterStep() {
        repeat(3) { assertEquals(emptyList<Call>(), sample(ACTION_SCROLL, vScroll = 0.25f)) }
        assertEquals(listOf(ptr(10, 10, 8), ptr(10, 10, 0)), sample(ACTION_SCROLL, vScroll = 0.25f))
    }

    @Test
    fun reversingTheWheelDropsTheLeftoverFraction() {
        assertEquals(emptyList<Call>(), sample(ACTION_SCROLL, vScroll = 0.75f))
        // Without the reset, 0.75 - 1.0 = -0.25 would emit nothing.
        assertEquals(listOf(ptr(10, 10, 16), ptr(10, 10, 0)), sample(ACTION_SCROLL, vScroll = -1f))
    }

    @Test
    fun oneEventEmitsAtMostTenStepsAndTheExcessIsDropped() {
        val tenPairs = List(10) { listOf(ptr(10, 10, 8), ptr(10, 10, 0)) }.flatten()
        assertEquals(tenPairs, sample(ACTION_SCROLL, vScroll = 25f))
        assertEquals(emptyList<Call>(), sample(ACTION_SCROLL, vScroll = 0f)) // the 15 excess steps are gone
        assertEquals(listOf(ptr(10, 10, 8), ptr(10, 10, 0)), sample(ACTION_SCROLL, vScroll = 1f))
    }

    @Test
    fun wheelLeavesTheDedupeStateAtThePointerPosition() {
        assertEquals(listOf(ptr(10, 10, 0)), sample(ACTION_MOVE, 10f, 10f))
        assertEquals(listOf(ptr(10, 10, 8), ptr(10, 10, 0)), sample(ACTION_SCROLL, 10f, 10f, vScroll = 1f))
        assertEquals(emptyList<Call>(), sample(ACTION_MOVE, 10f, 10f)) // same spot as the wheel: nothing new
        assertEquals(listOf(ptr(12, 10, 0)), sample(ACTION_MOVE, 12f, 10f))
    }

    @Test
    fun wheelWhileDraggingCarriesTheHeldButtonInBothSteps() {
        assertEquals(listOf(ptr(10, 10, 1)), sample(ACTION_DOWN, 10f, 10f, BUTTON_PRIMARY))
        assertEquals(
            listOf(ptr(10, 10, 9), ptr(10, 10, 1)),
            sample(ACTION_SCROLL, 10f, 10f, BUTTON_PRIMARY, vScroll = 1f),
        )
        assertEquals(emptyList<Call>(), sample(ACTION_MOVE, 10f, 10f, BUTTON_PRIMARY))
    }

    @Test
    fun backAndForwardAreKeysymsNotButtonBits() {
        // First sample of a press: the position goes out with mask 0, then one key down.
        assertEquals(listOf(ptr(1, 1, 0), key(back, true)), sample(ACTION_BUTTON_PRESS, 1f, 1f, BUTTON_BACK))
        // Still held while moving: no second key down, and no bit in the pointer mask.
        assertEquals(listOf(ptr(2, 2, 0)), sample(ACTION_MOVE, 2f, 2f, BUTTON_BACK))
        assertEquals(listOf(key(back, false)), sample(ACTION_BUTTON_RELEASE, 2f, 2f, 0))
    }

    @Test
    fun forwardButtonSendsXF86Forward() {
        assertEquals(listOf(ptr(1, 1, 0), key(forward, true)), sample(ACTION_BUTTON_PRESS, 1f, 1f, BUTTON_FORWARD))
        assertEquals(listOf(key(forward, false)), sample(ACTION_BUTTON_RELEASE, 1f, 1f, 0))
    }

    @Test
    fun cancelReleasesTheHeldButtonAndTheNavigationKey() {
        assertEquals(
            listOf(ptr(3, 4, 1), key(back, true)),
            sample(ACTION_DOWN, 3f, 4f, BUTTON_PRIMARY or BUTTON_BACK),
        )
        assertEquals(listOf(ptr(3, 4, 0), key(back, false)), sample(ACTION_CANCEL, 3f, 4f, 0))
        assertEquals(emptyList<Call>(), sample(ACTION_CANCEL, 3f, 4f, 0)) // nothing left to release
    }

    @Test
    fun releaseAllIsIdempotent() {
        assertEquals(listOf(ptr(5, 5, 1)), sample(ACTION_DOWN, 5f, 5f, BUTTON_PRIMARY))
        assertEquals(listOf(ptr(5, 5, 0)), release())
        assertEquals(emptyList<Call>(), release())
    }

    @Test
    fun releaseAllWithNothingHeldSendsNothing() {
        assertEquals(emptyList<Call>(), release())
    }

    @Test
    fun releaseAllAlsoClearsAHeldWheelFraction() {
        assertEquals(emptyList<Call>(), sample(ACTION_SCROLL, vScroll = 0.75f))
        core.releaseAll()
        assertEquals(emptyList<Call>(), sample(ACTION_SCROLL, vScroll = 0.25f)) // 0.25, not 1.0
    }

    @Test
    fun nothingIsSentBeforeTheGeometryIsKnown() {
        val fresh = PointerCore(sink)
        assertTrue(fresh.onSample(ACTION_DOWN, 5f, 5f, BUTTON_PRIMARY, 0f, 0f))
        assertTrue(fresh.onSample(ACTION_SCROLL, 5f, 5f, 0, 1f, 0f))
        assertTrue(fresh.onSample(ACTION_BUTTON_PRESS, 5f, 5f, BUTTON_BACK, 0f, 0f))
        assertEquals(emptyList<Call>(), sink.flush())

        fresh.setGeometry(0, 600, 800, 600) // still invalid
        assertTrue(fresh.onSample(ACTION_MOVE, 5f, 5f, BUTTON_PRIMARY, 0f, 0f))
        assertEquals(emptyList<Call>(), sink.flush())

        fresh.setGeometry(800, 600, 800, 600)
        assertTrue(fresh.onSample(ACTION_MOVE, 5f, 5f, BUTTON_PRIMARY, 0f, 0f))
        // The back key was never sent, so no key up follows: only the pointer goes out.
        assertEquals(listOf(ptr(5, 5, 1)), sink.flush())
    }

    @Test
    fun hoverEnterAndMoveSendButHoverExitDoesNot() {
        assertEquals(listOf(ptr(20, 30, 0)), sample(ACTION_HOVER_ENTER, 20f, 30f))
        assertEquals(emptyList<Call>(), sample(ACTION_HOVER_MOVE, 20f, 30f))
        assertEquals(listOf(ptr(21, 30, 0)), sample(ACTION_HOVER_MOVE, 21f, 30f))
        assertEquals(emptyList<Call>(), sample(ACTION_HOVER_EXIT, 0f, 0f))
    }

    @Test
    fun unknownActionsAreConsumedButIgnored() {
        assertEquals(emptyList<Call>(), sample(ACTION_OUTSIDE, 3f, 3f, BUTTON_PRIMARY))
    }
}
