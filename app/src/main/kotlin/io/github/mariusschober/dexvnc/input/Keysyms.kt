package io.github.mariusschober.dexvnc.input

import android.view.KeyEvent

/**
 * X11 keysyms used by the keyboard translator (values as in TigerVNC common/rfb/keysymdef.h),
 * and the Android key codes that print no character. Printable keys go through the device's key
 * character map instead (see [KeyTranslator]).
 */
object Keysyms {
    const val XK_BackSpace = 0xff08
    const val XK_Tab = 0xff09
    const val XK_Return = 0xff0d
    const val XK_Pause = 0xff13
    const val XK_Scroll_Lock = 0xff14
    const val XK_Escape = 0xff1b
    const val XK_Home = 0xff50
    const val XK_Left = 0xff51
    const val XK_Up = 0xff52
    const val XK_Right = 0xff53
    const val XK_Down = 0xff54
    const val XK_Page_Up = 0xff55
    const val XK_Page_Down = 0xff56
    const val XK_End = 0xff57
    const val XK_Print = 0xff61
    const val XK_Insert = 0xff63
    const val XK_Menu = 0xff67
    const val XK_Num_Lock = 0xff7f
    const val XK_KP_Enter = 0xff8d
    const val XK_KP_Home = 0xff95
    const val XK_KP_Left = 0xff96
    const val XK_KP_Up = 0xff97
    const val XK_KP_Right = 0xff98
    const val XK_KP_Down = 0xff99
    const val XK_KP_Prior = 0xff9a
    const val XK_KP_Next = 0xff9b
    const val XK_KP_End = 0xff9c
    const val XK_KP_Begin = 0xff9d
    const val XK_KP_Insert = 0xff9e
    const val XK_KP_Delete = 0xff9f
    const val XK_KP_Multiply = 0xffaa
    const val XK_KP_Add = 0xffab
    const val XK_KP_Separator = 0xffac
    const val XK_KP_Subtract = 0xffad
    const val XK_KP_Decimal = 0xffae
    const val XK_KP_Divide = 0xffaf
    /** XK_KP_0 .. XK_KP_9 are consecutive (0xffb0 .. 0xffb9). */
    const val XK_KP_0 = 0xffb0
    const val XK_KP_Equal = 0xffbd
    /** XK_F1 .. XK_F24 are consecutive (0xffbe .. 0xffd5). */
    const val XK_F1 = 0xffbe
    const val XK_F13 = 0xffca
    const val XK_Shift_L = 0xffe1
    const val XK_Shift_R = 0xffe2
    const val XK_Control_L = 0xffe3
    const val XK_Control_R = 0xffe4
    const val XK_Caps_Lock = 0xffe5
    const val XK_Alt_L = 0xffe9
    const val XK_Alt_R = 0xffea
    const val XK_Super_L = 0xffeb
    const val XK_Super_R = 0xffec
    const val XK_Delete = 0xffff
    const val XK_ISO_Level3_Shift = 0xfe03

    /** Keypad digits 0..9 with NumLock off: KP_Insert, KP_End, KP_Down, KP_Next, KP_Left, ... */
    private val KP_NAV_DIGITS = intArrayOf(
        XK_KP_Insert, XK_KP_End, XK_KP_Down, XK_KP_Next, XK_KP_Left,
        XK_KP_Begin, XK_KP_Right, XK_KP_Home, XK_KP_Up, XK_KP_Prior,
    )

    /**
     * Keysym for an Android key code that prints no character, or 0 if the key is printable or
     * unknown. [numLock] selects the keypad digits, [altGr] whether Right Alt is ISO_Level3_Shift
     * (the layout has AltGr characters) or plain Alt_R.
     */
    fun forKeyCode(keyCode: Int, numLock: Boolean, altGr: Boolean): Int = when (keyCode) {
        KeyEvent.KEYCODE_ESCAPE -> XK_Escape
        KeyEvent.KEYCODE_TAB -> XK_Tab
        KeyEvent.KEYCODE_ENTER -> XK_Return
        KeyEvent.KEYCODE_DEL -> XK_BackSpace
        KeyEvent.KEYCODE_FORWARD_DEL -> XK_Delete
        KeyEvent.KEYCODE_INSERT -> XK_Insert
        KeyEvent.KEYCODE_MOVE_HOME -> XK_Home
        KeyEvent.KEYCODE_MOVE_END -> XK_End
        KeyEvent.KEYCODE_PAGE_UP -> XK_Page_Up
        KeyEvent.KEYCODE_PAGE_DOWN -> XK_Page_Down
        // Physical arrow keys arrive as DPAD codes on Android.
        KeyEvent.KEYCODE_DPAD_LEFT -> XK_Left
        KeyEvent.KEYCODE_DPAD_UP -> XK_Up
        KeyEvent.KEYCODE_DPAD_RIGHT -> XK_Right
        KeyEvent.KEYCODE_DPAD_DOWN -> XK_Down
        in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> XK_F1 + (keyCode - KeyEvent.KEYCODE_F1)
        in KeyEvent.KEYCODE_F13..KeyEvent.KEYCODE_F24 -> XK_F13 + (keyCode - KeyEvent.KEYCODE_F13)
        KeyEvent.KEYCODE_SYSRQ -> XK_Print
        KeyEvent.KEYCODE_BREAK -> XK_Pause
        KeyEvent.KEYCODE_MENU -> XK_Menu
        KeyEvent.KEYCODE_SCROLL_LOCK -> XK_Scroll_Lock
        KeyEvent.KEYCODE_NUM_LOCK -> XK_Num_Lock
        KeyEvent.KEYCODE_CAPS_LOCK -> XK_Caps_Lock
        KeyEvent.KEYCODE_SHIFT_LEFT -> XK_Shift_L
        KeyEvent.KEYCODE_SHIFT_RIGHT -> XK_Shift_R
        KeyEvent.KEYCODE_CTRL_LEFT -> XK_Control_L
        KeyEvent.KEYCODE_CTRL_RIGHT -> XK_Control_R
        KeyEvent.KEYCODE_ALT_LEFT -> XK_Alt_L
        KeyEvent.KEYCODE_ALT_RIGHT -> if (altGr) XK_ISO_Level3_Shift else XK_Alt_R
        KeyEvent.KEYCODE_META_LEFT -> XK_Super_L
        KeyEvent.KEYCODE_META_RIGHT -> XK_Super_R
        in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> {
            val digit = keyCode - KeyEvent.KEYCODE_NUMPAD_0
            if (numLock) XK_KP_0 + digit else KP_NAV_DIGITS[digit]
        }
        KeyEvent.KEYCODE_NUMPAD_DOT -> if (numLock) XK_KP_Decimal else XK_KP_Delete
        KeyEvent.KEYCODE_NUMPAD_DIVIDE -> XK_KP_Divide
        KeyEvent.KEYCODE_NUMPAD_MULTIPLY -> XK_KP_Multiply
        KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> XK_KP_Subtract
        KeyEvent.KEYCODE_NUMPAD_ADD -> XK_KP_Add
        KeyEvent.KEYCODE_NUMPAD_ENTER -> XK_KP_Enter
        KeyEvent.KEYCODE_NUMPAD_EQUALS -> XK_KP_Equal
        KeyEvent.KEYCODE_NUMPAD_COMMA -> XK_KP_Separator
        else -> 0
    }
}
