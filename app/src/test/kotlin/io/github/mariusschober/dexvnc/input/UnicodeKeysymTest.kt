package io.github.mariusschober.dexvnc.input

import org.junit.Assert.assertEquals
import org.junit.Test

class UnicodeKeysymTest {

    @Test
    fun latin1CharactersMapToTheirOwnValue() {
        assertEquals(0x61, UnicodeKeysym.fromCodePoint('a'.code))
        assertEquals(0x20, UnicodeKeysym.fromCodePoint(' '.code))
        assertEquals(0x7e, UnicodeKeysym.fromCodePoint('~'.code))
        assertEquals(0xa0, UnicodeKeysym.fromCodePoint(0xa0))
        assertEquals(0xe9, UnicodeKeysym.fromCodePoint(0xe9))   // e acute
        assertEquals(0xf1, UnicodeKeysym.fromCodePoint(0xf1))   // n tilde
        assertEquals(0xff, UnicodeKeysym.fromCodePoint(0xff))
    }

    @Test
    fun charactersOutsideLatin1UseTheKeysymTable() {
        assertEquals(0x20ac, UnicodeKeysym.fromCodePoint(0x20ac))   // euro sign
        assertEquals(0x7e1, UnicodeKeysym.fromCodePoint(0x3b1))     // Greek alpha
        assertEquals(0x1a2, UnicodeKeysym.fromCodePoint(0x2d8))     // breve
        assertEquals(0x1a3, UnicodeKeysym.fromCodePoint(0x141))     // L with stroke
    }

    @Test
    fun unmappedCodePointsUseTheUnicodeKeysymRange() {
        assertEquals(0x01004e2d, UnicodeKeysym.fromCodePoint(0x4e2d))    // CJK ideograph
        assertEquals(0x0101f600, UnicodeKeysym.fromCodePoint(0x1f600))
    }

    @Test
    fun controlCharactersSurrogatesAndPrivateUseGiveZero() {
        assertEquals(0, UnicodeKeysym.fromCodePoint(0x01))
        assertEquals(0, UnicodeKeysym.fromCodePoint(0x0a))
        assertEquals(0, UnicodeKeysym.fromCodePoint(0x7f))
        assertEquals(0, UnicodeKeysym.fromCodePoint(0x9b))
        assertEquals(0, UnicodeKeysym.fromCodePoint(0xd800))
        assertEquals(0, UnicodeKeysym.fromCodePoint(0xe000))
        assertEquals(0, UnicodeKeysym.fromCodePoint(0x110000))
    }

    @Test
    fun combiningAccentsAreDeadKeysyms() {
        assertEquals(0xfe51, UnicodeKeysym.fromCodePoint(0x301))   // dead_acute
        assertEquals(0xfe50, UnicodeKeysym.fromCodePoint(0x300))   // dead_grave
    }

    @Test
    fun spacingFormsOfDeadKeyAccents() {
        assertEquals(0xb4, UnicodeKeysym.spacingAccent(0x301))     // acute
        assertEquals(0x60, UnicodeKeysym.spacingAccent(0x300))     // grave
        assertEquals(0x5e, UnicodeKeysym.spacingAccent(0x302))     // circumflex
        assertEquals(0x7e, UnicodeKeysym.spacingAccent(0x303))     // tilde
        assertEquals(0xa8, UnicodeKeysym.spacingAccent(0x308))     // diaeresis
        assertEquals(0xb0, UnicodeKeysym.spacingAccent(0x30a))     // ring above, as degree sign
        assertEquals(0x1a2, UnicodeKeysym.spacingAccent(0x306))    // breve
        assertEquals(0x1b7, UnicodeKeysym.spacingAccent(0x30c))    // caron
        assertEquals(0xb8, UnicodeKeysym.spacingAccent(0x327))     // cedilla
        assertEquals(0, UnicodeKeysym.spacingAccent(0x345))        // no spacing form in the table
    }
}
