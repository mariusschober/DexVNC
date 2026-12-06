package io.github.mariusschober.dexvnc.input

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyTranslatorTest {

    private data class Sent(val id: Int, val qnum: Int, val keysym: Int, val down: Boolean)

    private val sent = mutableListOf<Sent>()
    private val translator = KeyTranslator(KeySink { id, qnum, keysym, down -> sent += Sent(id, qnum, keysym, down) })
    private val map = FakeSpanishCharMap()

    private fun down(keyCode: Int, scan: Int = 0, meta: Int = 0, repeat: Int = 0): Boolean =
        translator.onKeyInput(KeyInput(KeyEvent.ACTION_DOWN, keyCode, scan, meta, repeat), map)

    private fun up(keyCode: Int, scan: Int = 0, meta: Int = 0): Boolean =
        translator.onKeyInput(KeyInput(KeyEvent.ACTION_UP, keyCode, scan, meta, 0), map)

    private fun press(id: Int, qnum: Int, keysym: Int) = listOf(Sent(id, qnum, keysym, true), Sent(id, qnum, keysym, false))

    @Test
    fun plainLetterIsSentOnDownAndReleasedOnUp() {
        assertTrue(down(KeyEvent.KEYCODE_A, scan = 30))
        assertTrue(up(KeyEvent.KEYCODE_A, scan = 30))
        assertEquals(press(30, 0x1e, 'a'.code), sent)
    }

    @Test
    fun releasingShiftBeforeTheKeyReleasesTheShiftedKeysym() {
        down(KeyEvent.KEYCODE_SHIFT_LEFT, scan = 42, meta = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON)
        down(KeyEvent.KEYCODE_1, scan = 2, meta = KeyEvent.META_SHIFT_ON)
        up(KeyEvent.KEYCODE_SHIFT_LEFT, scan = 42, meta = 0)
        up(KeyEvent.KEYCODE_1, scan = 2, meta = 0)
        assertEquals(
            listOf(
                Sent(42, 0x2a, 0xffe1, true),
                Sent(2, 0x02, '!'.code, true),
                Sent(42, 0x2a, 0xffe1, false),
                Sent(2, 0x02, '!'.code, false),
            ),
            sent,
        )
    }

    @Test
    fun ctrlCSendsControlLThenLowercaseC() {
        val ctrl = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        down(KeyEvent.KEYCODE_CTRL_LEFT, scan = 29, meta = ctrl)
        down(KeyEvent.KEYCODE_C, scan = 46, meta = ctrl)
        assertEquals(Sent(29, 0x1d, 0xffe3, true), sent[0])
        assertEquals(Sent(46, 0x2e, 'c'.code, true), sent[1])
    }

    @Test
    fun altGrTwoSendsIsoLevel3ShiftThenAt() {
        val altGr = KeyEvent.META_ALT_ON or KeyEvent.META_ALT_RIGHT_ON
        down(KeyEvent.KEYCODE_ALT_RIGHT, scan = 100, meta = altGr)
        down(KeyEvent.KEYCODE_2, scan = 3, meta = altGr)
        assertEquals(Sent(100, 0xb8, 0xfe03, true), sent[0])
        assertEquals(Sent(3, 0x03, '@'.code, true), sent[1])
    }

    @Test
    fun rightAltWithoutAltGrLayoutIsPlainAltR() {
        val local = mutableListOf<Sent>()
        val translatorNoAltGr = KeyTranslator(KeySink { id, qnum, keysym, down -> local += Sent(id, qnum, keysym, down) })
        translatorNoAltGr.onKeyInput(
            KeyInput(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ALT_RIGHT, 100, KeyEvent.META_ALT_ON, 0),
            FakeSpanishCharMap(hasAltGr = false),
        )
        assertEquals(listOf(Sent(100, 0xb8, 0xffea, true)), local)
    }

    @Test
    fun altGrEGivesEuroSign() {
        down(KeyEvent.KEYCODE_E, scan = 18, meta = KeyEvent.META_ALT_ON or KeyEvent.META_ALT_RIGHT_ON)
        assertEquals(listOf(Sent(18, 0x12, 0x20ac, true)), sent)
    }

    @Test
    fun spanishEnyeIsSentAsLatin1() {
        down(KeyEvent.KEYCODE_SEMICOLON, scan = 39)
        up(KeyEvent.KEYCODE_SEMICOLON, scan = 39)
        assertEquals(press(39, 0x27, 0xf1), sent)
    }

    @Test
    fun deadAcuteThenAComposesToAAcute() {
        assertTrue(down(KeyEvent.KEYCODE_APOSTROPHE, scan = 40))
        assertTrue(up(KeyEvent.KEYCODE_APOSTROPHE, scan = 40))
        assertEquals(emptyList<Sent>(), sent)
        down(KeyEvent.KEYCODE_A, scan = 30)
        up(KeyEvent.KEYCODE_A, scan = 30)
        assertEquals(press(30, 0x1e, 0xe1), sent)
    }

    @Test
    fun deadAcuteThenKSendsSpacingAccentThenK() {
        down(KeyEvent.KEYCODE_APOSTROPHE, scan = 40)
        up(KeyEvent.KEYCODE_APOSTROPHE, scan = 40)
        down(KeyEvent.KEYCODE_K, scan = 37)
        up(KeyEvent.KEYCODE_K, scan = 37)
        assertEquals(press(0x300b4, 0, 0xb4) + press(37, 0x25, 'k'.code), sent)
    }

    @Test
    fun deadAcuteThenSpaceGivesOnlyTheAccent() {
        down(KeyEvent.KEYCODE_APOSTROPHE, scan = 40)
        up(KeyEvent.KEYCODE_APOSTROPHE, scan = 40)
        down(KeyEvent.KEYCODE_SPACE, scan = 57)
        up(KeyEvent.KEYCODE_SPACE, scan = 57)
        assertEquals(press(0x300b4, 0, 0xb4), sent)
    }

    @Test
    fun escapeCancelsDeadKeyAndIsNotForwarded() {
        down(KeyEvent.KEYCODE_APOSTROPHE, scan = 40)
        assertTrue(down(KeyEvent.KEYCODE_ESCAPE, scan = 1))
        assertTrue(up(KeyEvent.KEYCODE_ESCAPE, scan = 1))
        assertEquals(emptyList<Sent>(), sent)
        down(KeyEvent.KEYCODE_A, scan = 30)
        assertEquals(Sent(30, 0x1e, 'a'.code, true), sent[0])
    }

    @Test
    fun backSpaceCancelsDeadKey() {
        down(KeyEvent.KEYCODE_APOSTROPHE, scan = 40)
        assertTrue(down(KeyEvent.KEYCODE_DEL, scan = 14))
        up(KeyEvent.KEYCODE_DEL, scan = 14)
        assertEquals(emptyList<Sent>(), sent)
        down(KeyEvent.KEYCODE_A, scan = 30)
        assertEquals(Sent(30, 0x1e, 'a'.code, true), sent[0])
    }

    @Test
    fun modifierDoesNotCancelDeadKey() {
        down(KeyEvent.KEYCODE_APOSTROPHE, scan = 40)
        down(KeyEvent.KEYCODE_SHIFT_LEFT, scan = 42, meta = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON)
        up(KeyEvent.KEYCODE_SHIFT_LEFT, scan = 42)
        down(KeyEvent.KEYCODE_A, scan = 30)
        assertEquals(press(42, 0x2a, 0xffe1) + listOf(Sent(30, 0x1e, 0xe1, true)), sent)
    }

    @Test
    fun forwardedKeyAfterDeadKeyLeavesTheAccentPending() {
        down(KeyEvent.KEYCODE_APOSTROPHE, scan = 40)
        down(KeyEvent.KEYCODE_TAB, scan = 15)
        up(KeyEvent.KEYCODE_TAB, scan = 15)
        down(KeyEvent.KEYCODE_A, scan = 30)
        assertEquals(press(15, 0x0f, 0xff09), sent.subList(0, 2))
        assertEquals(Sent(30, 0x1e, 0xe1, true), sent[2])
    }

    @Test
    fun secondDeadKeyFlushesTheFirstAndComposesWithTheLetter() {
        down(KeyEvent.KEYCODE_APOSTROPHE, scan = 40)
        down(KeyEvent.KEYCODE_LEFT_BRACKET, scan = 26)
        down(KeyEvent.KEYCODE_A, scan = 30)
        assertEquals(listOf(Sent(0x300b4, 0, 0xb4, true), Sent(0x300b4, 0, 0xb4, false)), sent.subList(0, 2))
        assertEquals(Sent(30, 0x1e, 0xe0, true), sent[2])
    }

    @Test
    fun heldDeadKeyRepeatChangesNothing() {
        down(KeyEvent.KEYCODE_APOSTROPHE, scan = 40)
        assertTrue(down(KeyEvent.KEYCODE_APOSTROPHE, scan = 40, repeat = 1))
        assertEquals(emptyList<Sent>(), sent)
        down(KeyEvent.KEYCODE_A, scan = 30)
        assertEquals(Sent(30, 0x1e, 0xe1, true), sent[0])
    }

    @Test
    fun repeatsSendTheSameKeysymAndReleaseMatches() {
        down(KeyEvent.KEYCODE_A, scan = 30)
        down(KeyEvent.KEYCODE_A, scan = 30, repeat = 1)
        down(KeyEvent.KEYCODE_A, scan = 30, repeat = 2)
        up(KeyEvent.KEYCODE_A, scan = 30)
        assertEquals(
            listOf(
                Sent(30, 0x1e, 'a'.code, true),
                Sent(30, 0x1e, 'a'.code, true),
                Sent(30, 0x1e, 'a'.code, true),
                Sent(30, 0x1e, 'a'.code, false),
            ),
            sent,
        )
    }

    @Test
    fun repeatAfterComposedPressUsesTheComposedKeysym() {
        down(KeyEvent.KEYCODE_APOSTROPHE, scan = 40)
        down(KeyEvent.KEYCODE_A, scan = 30)
        down(KeyEvent.KEYCODE_A, scan = 30, repeat = 1)
        assertEquals(Sent(30, 0x1e, 0xe1, true), sent[1])
    }

    @Test
    fun upForUnknownKeyIsConsumedAndSendsNothing() {
        assertTrue(up(KeyEvent.KEYCODE_Z, scan = 44))
        assertEquals(emptyList<Sent>(), sent)
    }

    @Test
    fun f8OpensMenuOnlyWithoutModifiersAndSendsNothing() {
        var menuCalls = 0
        translator.onMenuKey = { menuCalls++ }
        assertTrue(down(KeyEvent.KEYCODE_F8, scan = 66))
        assertTrue(down(KeyEvent.KEYCODE_F8, scan = 66, repeat = 1))
        assertTrue(up(KeyEvent.KEYCODE_F8, scan = 66))
        assertEquals(1, menuCalls)
        assertEquals(emptyList<Sent>(), sent)
    }

    @Test
    fun shiftF8IsForwarded() {
        translator.onMenuKey = { throw AssertionError("menu must not open with Shift") }
        down(KeyEvent.KEYCODE_F8, scan = 66, meta = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON)
        up(KeyEvent.KEYCODE_F8, scan = 66)
        assertEquals(press(66, 0x42, 0xffc5), sent)
    }

    @Test
    fun f8IsForwardedWhenNoMenuIsInstalled() {
        down(KeyEvent.KEYCODE_F8, scan = 66)
        up(KeyEvent.KEYCODE_F8, scan = 66)
        assertEquals(press(66, 0x42, 0xffc5), sent)
    }

    @Test
    fun keypadDigitsFollowNumLock() {
        down(KeyEvent.KEYCODE_NUMPAD_7, scan = 71, meta = KeyEvent.META_NUM_LOCK_ON)
        up(KeyEvent.KEYCODE_NUMPAD_7, scan = 71, meta = KeyEvent.META_NUM_LOCK_ON)
        down(KeyEvent.KEYCODE_NUMPAD_7, scan = 71, meta = 0)
        up(KeyEvent.KEYCODE_NUMPAD_7, scan = 71, meta = 0)
        assertEquals(press(71, 0x47, 0xffb7) + press(71, 0x47, 0xff95), sent)
    }

    @Test
    fun keypadDotFollowsNumLock() {
        down(KeyEvent.KEYCODE_NUMPAD_DOT, scan = 83, meta = KeyEvent.META_NUM_LOCK_ON)
        up(KeyEvent.KEYCODE_NUMPAD_DOT, scan = 83, meta = KeyEvent.META_NUM_LOCK_ON)
        down(KeyEvent.KEYCODE_NUMPAD_DOT, scan = 83, meta = 0)
        up(KeyEvent.KEYCODE_NUMPAD_DOT, scan = 83, meta = 0)
        assertEquals(press(83, 0x53, 0xffae) + press(83, 0x53, 0xff9f), sent)
    }

    @Test
    fun phoneKeysReturnFalseAndSendNothing() {
        assertFalse(down(KeyEvent.KEYCODE_VOLUME_UP, scan = 115))
        assertFalse(up(KeyEvent.KEYCODE_VOLUME_UP, scan = 115))
        assertFalse(down(KeyEvent.KEYCODE_BACK))
        assertFalse(down(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
        assertEquals(emptyList<Sent>(), sent)
    }

    @Test
    fun releaseAllReleasesInReversePressOrderAndClears() {
        down(KeyEvent.KEYCODE_A, scan = 30)
        down(KeyEvent.KEYCODE_B, scan = 48)
        down(KeyEvent.KEYCODE_C, scan = 46)
        sent.clear()
        translator.releaseAll()
        assertEquals(
            listOf(Sent(46, 0x2e, 'c'.code, false), Sent(48, 0x30, 'b'.code, false), Sent(30, 0x1e, 'a'.code, false)),
            sent,
        )
        sent.clear()
        translator.releaseAll()
        assertEquals(emptyList<Sent>(), sent)
    }

    @Test
    fun releaseAllClearsAPendingDeadKey() {
        down(KeyEvent.KEYCODE_APOSTROPHE, scan = 40)
        translator.releaseAll()
        down(KeyEvent.KEYCODE_A, scan = 30)
        assertEquals(Sent(30, 0x1e, 'a'.code, true), sent[0])
    }

    @Test
    fun syncLocksDoesNothingUntilTheServerReports() {
        translator.syncLocks(KeyEvent.META_CAPS_LOCK_ON)
        assertEquals(emptyList<Sent>(), sent)
    }

    @Test
    fun syncLocksTogglesCapsOnceUntilTheServerReports() {
        translator.onServerLedState(capsLock = false, numLock = false, scrollLock = false)
        translator.syncLocks(KeyEvent.META_CAPS_LOCK_ON)
        translator.syncLocks(KeyEvent.META_CAPS_LOCK_ON)
        assertEquals(press(0x3ffe5, 0x3a, 0xffe5), sent)

        translator.onServerLedState(capsLock = true, numLock = false, scrollLock = false)
        translator.syncLocks(KeyEvent.META_CAPS_LOCK_ON)
        assertEquals(press(0x3ffe5, 0x3a, 0xffe5), sent)

        translator.syncLocks(0)
        assertEquals(press(0x3ffe5, 0x3a, 0xffe5) + press(0x3ffe5, 0x3a, 0xffe5), sent)
    }

    @Test
    fun syncLocksTogglesNumLock() {
        translator.onServerLedState(capsLock = false, numLock = true, scrollLock = false)
        translator.syncLocks(0)
        assertEquals(press(0x3ff7f, 0x45, 0xff7f), sent)
    }

    @Test
    fun ctrlAltDeleteSequenceIsPressedInOrderAndReleasedInReverse() {
        translator.sendCtrlAltDel()
        assertEquals(
            listOf(
                Sent(0x3ffe3, 0x1d, 0xffe3, true),
                Sent(0x3ffe9, 0x38, 0xffe9, true),
                Sent(0x3ffff, 0xd3, 0xffff, true),
                Sent(0x3ffff, 0xd3, 0xffff, false),
                Sent(0x3ffe9, 0x38, 0xffe9, false),
                Sent(0x3ffe3, 0x1d, 0xffe3, false),
            ),
            sent,
        )
    }

    @Test
    fun tapKeysymSendsPressAndRelease() {
        translator.tapKeysym(0xb4)
        assertEquals(press(0x300b4, 0, 0xb4), sent)
    }

    @Test
    @Suppress("DEPRECATION") // ACTION_MULTIPLE is deprecated, but the platform still sends it for character-only events.
    fun multipleWithUnknownKeyCodeTapsEachCodePoint() {
        translator.onKeyInput(
            KeyInput(KeyEvent.ACTION_MULTIPLE, KeyEvent.KEYCODE_UNKNOWN, 0, 0, 0, "é€"),
            map,
        )
        assertEquals(press(0, 0, 0xe9) + press(0, 0, 0x20ac), sent)
    }

    @Test
    fun arrowKeysAreDpadCodesOnAndroid() {
        down(KeyEvent.KEYCODE_DPAD_LEFT, scan = 105)
        up(KeyEvent.KEYCODE_DPAD_LEFT, scan = 105)
        assertEquals(press(105, 0xcb, 0xff51), sent)
    }

    @Test
    fun functionKeysF1AndF13() {
        assertEquals(0xffbe, Keysyms.forKeyCode(KeyEvent.KEYCODE_F1, numLock = false, altGr = false))
        assertEquals(0xffc9, Keysyms.forKeyCode(KeyEvent.KEYCODE_F12, numLock = false, altGr = false))
        assertEquals(0xffca, Keysyms.forKeyCode(KeyEvent.KEYCODE_F13, numLock = false, altGr = false))
        assertEquals(0xffd5, Keysyms.forKeyCode(KeyEvent.KEYCODE_F24, numLock = false, altGr = false))
    }

    @Test
    fun capsLockKeyIsForwardedLikeAnyKey() {
        down(KeyEvent.KEYCODE_CAPS_LOCK, scan = 58)
        up(KeyEvent.KEYCODE_CAPS_LOCK, scan = 58)
        assertEquals(press(58, 0x3a, 0xffe5), sent)
    }

    @Test
    fun keyWithoutScanCodeGetsKeyCodeBasedId() {
        down(KeyEvent.KEYCODE_A, scan = 0)
        assertEquals(Sent(0x10000 + KeyEvent.KEYCODE_A, 0, 'a'.code, true), sent[0])
    }

    /** A Spanish layout with the characters the tests need. Modifiers are read from metaState. */
    private class FakeSpanishCharMap(override val hasAltGr: Boolean = true) : CharMap {

        override fun get(keyCode: Int, metaState: Int): Int {
            val shift = (metaState and KeyEvent.META_SHIFT_ON) != 0
            val upper = shift != ((metaState and KeyEvent.META_CAPS_LOCK_ON) != 0)
            val altGr = hasAltGr && (metaState and KeyEvent.META_ALT_RIGHT_ON) != 0
            if (keyCode == KeyEvent.KEYCODE_E && altGr) return 0x20ac
            return when (keyCode) {
                in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> {
                    val lower = 'a'.code + (keyCode - KeyEvent.KEYCODE_A)
                    if (upper) lower - 0x20 else lower
                }
                KeyEvent.KEYCODE_1 -> if (shift) '!'.code else '1'.code
                KeyEvent.KEYCODE_2 -> when {
                    altGr -> '@'.code
                    shift -> '"'.code
                    else -> '2'.code
                }
                KeyEvent.KEYCODE_SEMICOLON -> if (upper) 0xd1 else 0xf1
                KeyEvent.KEYCODE_APOSTROPHE -> COMBINING_ACCENT or 0x301
                KeyEvent.KEYCODE_LEFT_BRACKET -> COMBINING_ACCENT or 0x300
                KeyEvent.KEYCODE_SPACE -> ' '.code
                else -> 0
            }
        }

        override fun deadChar(accent: Int, c: Int): Int = when {
            accent == 0x301 && c == 'a'.code -> 0xe1
            accent == 0x301 && c == 'e'.code -> 0xe9
            accent == 0x300 && c == 'a'.code -> 0xe0
            else -> 0
        }
    }
}
