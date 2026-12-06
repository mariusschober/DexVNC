package io.github.mariusschober.dexvnc.input

import org.junit.Assert.assertEquals
import org.junit.Test

class QnumTableTest {

    @Test
    fun knownEvdevCodesMapToTheirQnum() {
        assertEquals(0x01, QnumTable.fromEvdev(1))     // KEY_ESC
        assertEquals(0x1d, QnumTable.fromEvdev(29))    // KEY_LEFTCTRL
        assertEquals(0x38, QnumTable.fromEvdev(56))    // KEY_LEFTALT
        assertEquals(0x9d, QnumTable.fromEvdev(97))    // KEY_RIGHTCTRL
        assertEquals(0xb8, QnumTable.fromEvdev(100))   // KEY_RIGHTALT
        assertEquals(0xc8, QnumTable.fromEvdev(103))   // KEY_UP
        assertEquals(0xd3, QnumTable.fromEvdev(111))   // KEY_DELETE
        assertEquals(0xdb, QnumTable.fromEvdev(125))   // KEY_LEFTMETA
    }

    @Test
    fun letterAndDigitKeys() {
        assertEquals(0x1e, QnumTable.fromEvdev(30))    // KEY_A
        assertEquals(0x2e, QnumTable.fromEvdev(46))    // KEY_C
        assertEquals(0x2c, QnumTable.fromEvdev(44))    // KEY_Z
        assertEquals(0x02, QnumTable.fromEvdev(2))     // KEY_1
    }

    @Test
    fun evdevCodeSharedByTwoQnumsUsesTheSmallerOne() {
        // KEY_SYSRQ is qnum 0x54 and also 0xb7; the smaller one wins.
        assertEquals(0x54, QnumTable.fromEvdev(99))
    }

    @Test
    fun unknownAbsentOrOutOfRangeCodesGiveZero() {
        assertEquals(0, QnumTable.fromEvdev(0))       // KEY_RESERVED, no scan code
        assertEquals(0, QnumTable.fromEvdev(-1))
        assertEquals(0, QnumTable.fromEvdev(255))
        assertEquals(0, QnumTable.fromEvdev(4000))
    }
}
