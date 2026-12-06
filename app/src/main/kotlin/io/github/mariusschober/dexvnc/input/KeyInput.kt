package io.github.mariusschober.dexvnc.input

/**
 * One Android key event, reduced to the fields the translator uses. Plain data, so the
 * translation logic can be unit-tested on the JVM.
 */
data class KeyInput(
    /** `KeyEvent.ACTION_DOWN`, `ACTION_UP` or `ACTION_MULTIPLE`. */
    val action: Int,
    val keyCode: Int,
    /** Linux evdev code of the key, or 0 when the event has none (virtual keyboards). */
    val scanCode: Int,
    val metaState: Int,
    val repeatCount: Int,
    /** Committed text of an `ACTION_MULTIPLE` event with `KEYCODE_UNKNOWN`; null otherwise. */
    val characters: String? = null,
)

/**
 * The part of `android.view.KeyCharacterMap` the translator needs, so the core runs without
 * the Android runtime. [AndroidCharMap] in KeyTranslator.kt wraps the real one.
 */
interface CharMap {
    /**
     * Same contract as `KeyCharacterMap.get(keyCode, metaState)`: the Unicode character, 0 if the
     * key produces none, or [COMBINING_ACCENT] or'ed with the accent for a dead key.
     */
    fun get(keyCode: Int, metaState: Int): Int

    /** Same contract as `KeyCharacterMap.getDeadChar(accent, c)`: the composed character, or 0. */
    fun deadChar(accent: Int, c: Int): Int

    /** True if Right Alt (AltGr) selects characters on this layout. */
    val hasAltGr: Boolean
}

/** Flag on a [CharMap.get] result that marks a dead key (`KeyCharacterMap.COMBINING_ACCENT`). */
const val COMBINING_ACCENT: Int = Int.MIN_VALUE

/** Mask that removes [COMBINING_ACCENT] from a dead key result (`KeyCharacterMap.COMBINING_ACCENT_MASK`). */
const val COMBINING_ACCENT_MASK: Int = Int.MAX_VALUE
