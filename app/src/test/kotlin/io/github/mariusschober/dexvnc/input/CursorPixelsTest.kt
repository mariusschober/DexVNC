package io.github.mariusschober.dexvnc.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CursorPixelsTest {

    private val opaqueRed = 0xFFFF0000.toInt()
    private val invisibleWithColour = 0x00FF8800 // alpha 0: invisible, whatever its colour bits

    @Test
    fun nullOrEmptyCursorsAreHidden() {
        assertTrue(CursorPixels.isHidden(null, 4, 4))
        assertTrue(CursorPixels.isHidden(IntArray(16) { opaqueRed }, 0, 4))
        assertTrue(CursorPixels.isHidden(IntArray(16) { opaqueRed }, 4, -1))
    }

    @Test
    fun cursorWithTooFewPixelsIsHidden() {
        assertTrue(CursorPixels.isHidden(IntArray(5) { opaqueRed }, 2, 3)) // needs 6
    }

    @Test
    fun fullyTransparentCursorIsHidden() {
        assertTrue(CursorPixels.isHidden(IntArray(9) { invisibleWithColour }, 3, 3))
    }

    @Test
    fun aSingleVisiblePixelMakesTheCursorVisible() {
        val pixels = IntArray(9) { invisibleWithColour }
        pixels[4] = 0x01000000 // alpha 1 is visible
        assertFalse(CursorPixels.isHidden(pixels, 3, 3))
        assertFalse(CursorPixels.isHidden(IntArray(9) { opaqueRed }, 3, 3))
    }

    @Test
    fun onlyTheWidthTimesHeightPixelsCount() {
        val pixels = IntArray(10) { invisibleWithColour }
        pixels[9] = opaqueRed // beyond the 3x3 image
        assertTrue(CursorPixels.isHidden(pixels, 3, 3))
    }

    @Test
    fun hotspotIsClampedIntoTheImage() {
        assertEquals(0, CursorPixels.clampHotspot(-3, 32))
        assertEquals(7, CursorPixels.clampHotspot(7, 32))
        assertEquals(31, CursorPixels.clampHotspot(40, 32))
        assertEquals(0, CursorPixels.clampHotspot(5, 1))
    }

    @Test
    fun contentHashIsStableForEqualContent() {
        val a = intArrayOf(0x80FF0000.toInt(), 0, -1)
        assertEquals(CursorPixels.contentHash(a, 3, 1), CursorPixels.contentHash(a.copyOf(), 3, 1))
    }

    @Test
    fun contentHashMatchesAFixedValue() {
        // FNV-1a 64 over the words 0x80FF0000, 0x00000000, 0xFFFFFFFF. This must never change:
        // a changed value would silently split the icon cache between runs of the app.
        assertEquals(-937647628864729450L, CursorPixels.contentHash(intArrayOf(0x80FF0000.toInt(), 0, -1), 3, 1))
    }

    @Test
    fun contentHashChangesWithAnyPixelAlphaOrOrder() {
        val base = intArrayOf(0xFF112233.toInt(), 0xFF445566.toInt(), 0xFF778899.toInt(), 0xFFAABBCC.toInt())
        val hash = CursorPixels.contentHash(base, 2, 2)

        assertNotEquals(hash, CursorPixels.contentHash(base.copyOf().also { it[3] = 0xFFAABBCD.toInt() }, 2, 2))
        assertNotEquals(hash, CursorPixels.contentHash(base.copyOf().also { it[2] = 0x7F778899 }, 2, 2)) // alpha only
        assertNotEquals(hash, CursorPixels.contentHash(base.copyOf().also { it[0] = base[1]; it[1] = base[0] }, 2, 2))
    }

    @Test
    fun contentHashIgnoresPixelsBeyondTheImage() {
        assertEquals(
            CursorPixels.contentHash(intArrayOf(1, 2, 3, 4), 2, 2),
            CursorPixels.contentHash(intArrayOf(1, 2, 3, 4, 99, 99), 2, 2),
        )
    }
}
