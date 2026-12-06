package io.github.mariusschober.dexvnc.input

import android.view.KeyCharacterMap
import android.view.KeyEvent

/**
 * Translates Android hardware-keyboard [KeyEvent]s into RFB key events (keysym + qnum) for a server
 * that takes characters from keysyms (Xvnc). Specification: docs/ARCHITECTURE.md section 5.
 *
 * Each press sends the keysym chosen on its DOWN, and its UP releases that same keysym, so releasing
 * Shift before the key it modified cannot change the release. The logic is in [onKeyInput], which
 * works on plain [KeyInput] and [CharMap] values and is unit-tested on the JVM; [onKeyEvent] only
 * adapts an Android event to it.
 */
class KeyTranslator(private val sink: KeySink) {

    /** Invoked (instead of sending anything) when F8 is pressed without modifiers. */
    var onMenuKey: (() -> Unit)? = null

    /** What a key's DOWN sent: replayed on its auto-repeat and released on its UP. */
    private class Held(val keysym: Int, val qnum: Int)

    /** Keys held on the server, by systemKeyId, in press order. */
    private val held = LinkedHashMap<Int, Held>()

    /** Combining accent of a dead key that waits for the next character, or null. */
    private var pendingAccent: Int? = null

    /** Lock states the server reported; null until the first report. */
    private var serverCaps: Boolean? = null
    private var serverNum: Boolean? = null

    /** A lock was toggled on the server and its LED report has not arrived yet. */
    private var awaitingCapsLed = false
    private var awaitingNumLed = false

    /** One [CharMap] per input device, so each device's key character map is probed once. */
    private val charMaps = HashMap<Int, CharMap>()

    /** Returns true if the event was consumed (sent to the server or deliberately swallowed). */
    @Suppress("DEPRECATION") // KeyEvent.characters is deprecated, but the platform still sets it for character-only events.
    fun onKeyEvent(event: KeyEvent): Boolean {
        val map = charMaps.getOrPut(event.deviceId) { AndroidCharMap(event.keyCharacterMap) }
        return onKeyInput(
            KeyInput(event.action, event.keyCode, event.scanCode, event.metaState, event.repeatCount, event.characters),
            map,
        )
    }

    /** Releases every key currently held down (window focus lost, disconnect). */
    fun releaseAll() {
        val releases = held.map { (id, h) -> Triple(id, h.qnum, h.keysym) }.asReversed()
        held.clear()
        pendingAccent = null
        for ((id, qnum, keysym) in releases) sink.sendKey(id, qnum, keysym, false)
    }

    /** Lock LED state reported by the server. */
    @Suppress("UNUSED_PARAMETER")
    fun onServerLedState(capsLock: Boolean, numLock: Boolean, scrollLock: Boolean) {
        serverCaps = capsLock
        serverNum = numLock
        awaitingCapsLed = false
        awaitingNumLed = false
    }

    /**
     * Called on window focus gain with the local meta state. Toggles Caps Lock or Num Lock on the
     * server where its state differs from the local one (port of TigerVNC's pushLEDState). Does
     * nothing before the server has reported its LEDs, and does not toggle a lock again until the
     * server's report for the previous toggle arrives. Scroll Lock is not synced.
     */
    fun syncLocks(localMetaState: Int) {
        val localCaps = (localMetaState and KeyEvent.META_CAPS_LOCK_ON) != 0
        val localNum = (localMetaState and KeyEvent.META_NUM_LOCK_ON) != 0
        val caps = serverCaps
        if (caps != null && !awaitingCapsLed && caps != localCaps) {
            tap(syntheticId(Keysyms.XK_Caps_Lock), QNUM_CAPS_LOCK, Keysyms.XK_Caps_Lock)
            awaitingCapsLed = true
        }
        val num = serverNum
        if (num != null && !awaitingNumLed && num != localNum) {
            tap(syntheticId(Keysyms.XK_Num_Lock), QNUM_NUM_LOCK, Keysyms.XK_Num_Lock)
            awaitingNumLed = true
        }
    }

    /** Sends a press and release of [keysym] (the viewer menu's "Send F8"). */
    fun tapKeysym(keysym: Int) {
        tap(syntheticId(keysym), 0, keysym)
    }

    /** Sends Ctrl+Alt+Delete. */
    fun sendCtrlAltDel() {
        val ctrl = Keysyms.XK_Control_L
        val alt = Keysyms.XK_Alt_L
        val del = Keysyms.XK_Delete
        sink.sendKey(syntheticId(ctrl), QNUM_CONTROL_L, ctrl, true)
        sink.sendKey(syntheticId(alt), QNUM_ALT_L, alt, true)
        sink.sendKey(syntheticId(del), QNUM_DELETE, del, true)
        sink.sendKey(syntheticId(del), QNUM_DELETE, del, false)
        sink.sendKey(syntheticId(alt), QNUM_ALT_L, alt, false)
        sink.sendKey(syntheticId(ctrl), QNUM_CONTROL_L, ctrl, false)
    }

    /** Translates one event. [onKeyEvent] calls this; tests call it with a fake [CharMap]. */
    @Suppress("DEPRECATION") // ACTION_MULTIPLE is deprecated, but the platform still sends it for character-only events.
    internal fun onKeyInput(k: KeyInput, map: CharMap): Boolean {
        if (k.keyCode in PHONE_KEYS) return false
        return when (k.action) {
            KeyEvent.ACTION_DOWN -> onDown(k, map)
            KeyEvent.ACTION_UP -> onUp(k)
            KeyEvent.ACTION_MULTIPLE -> onMultiple(k)
            else -> false
        }
    }

    private fun onDown(k: KeyInput, map: CharMap): Boolean {
        val id = systemKeyId(k)
        val qnum = QnumTable.fromEvdev(k.scanCode)

        // Auto-repeat, or a second DOWN for a key that is already down: send what the first DOWN sent.
        val repeated = held[id]
        if (repeated != null) {
            sink.sendKey(id, repeated.qnum, repeated.keysym, true)
            return true
        }

        // F8 without modifiers opens the viewer menu. Its repeats are swallowed, so the menu opens once.
        if (k.keyCode == KeyEvent.KEYCODE_F8 && (k.metaState and MODIFIER_MASK) == 0) {
            val menu = onMenuKey
            if (menu != null) {
                if (k.repeatCount == 0) menu()
                return true
            }
        }

        // Escape and BackSpace cancel a pending dead key, and are not forwarded.
        if (pendingAccent != null && (k.keyCode == KeyEvent.KEYCODE_ESCAPE || k.keyCode == KeyEvent.KEYCODE_DEL)) {
            pendingAccent = null
            return true
        }

        val numLock = (k.metaState and KeyEvent.META_NUM_LOCK_ON) != 0
        val fixed = Keysyms.forKeyCode(k.keyCode, numLock, map.hasAltGr)
        if (fixed != 0) return press(id, qnum, fixed)

        return onCharacter(k, id, qnum, map)
    }

    /** A key that prints a character through the key character map (dead keys included). */
    private fun onCharacter(k: KeyInput, id: Int, qnum: Int, map: CharMap): Boolean {
        val c = map.get(k.keyCode, lookupMeta(k.metaState))
        if (c == 0) return false

        if ((c and COMBINING_ACCENT) != 0) {
            // Dead key: arm the accent and send nothing. Auto-repeat of a held dead key changes
            // nothing. A second dead key first emits the spacing form of the previous one.
            if (k.repeatCount == 0) {
                val previous = pendingAccent
                if (previous != null) flushAccent(previous)
                pendingAccent = c and COMBINING_ACCENT_MASK
            }
            return true
        }

        val accent = pendingAccent
        if (accent != null) {
            pendingAccent = null
            if (c == SPACE) {
                // A space after a dead key gives the accent's spacing form, and no space.
                if (flushAccent(accent)) return true
            } else {
                val composed = map.deadChar(accent, c)
                val composedKeysym = if (composed != 0) UnicodeKeysym.fromCodePoint(composed) else 0
                if (composedKeysym != 0) return press(id, qnum, composedKeysym)
                // Not a letter the accent combines with: the accent as its own character, then this key.
                flushAccent(accent)
            }
        }

        val keysym = UnicodeKeysym.fromCodePoint(c)
        return keysym != 0 && press(id, qnum, keysym)
    }

    private fun onUp(k: KeyInput): Boolean {
        val id = systemKeyId(k)
        // Not held: its DOWN was consumed (dead key, cancelled key, menu key), so nothing to release.
        val h = held.remove(id) ?: return true
        sink.sendKey(id, h.qnum, h.keysym, false)
        return true
    }

    /** Committed text without a key (ACTION_MULTIPLE with KEYCODE_UNKNOWN): tap each character. */
    private fun onMultiple(k: KeyInput): Boolean {
        if (k.keyCode != KeyEvent.KEYCODE_UNKNOWN) return false
        val text = k.characters ?: return true
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            val keysym = UnicodeKeysym.fromCodePoint(cp)
            if (keysym != 0) tap(0, 0, keysym)
        }
        return true
    }

    private fun press(id: Int, qnum: Int, keysym: Int): Boolean {
        held[id] = Held(keysym, qnum)
        sink.sendKey(id, qnum, keysym, true)
        return true
    }

    private fun tap(id: Int, qnum: Int, keysym: Int) {
        sink.sendKey(id, qnum, keysym, true)
        sink.sendKey(id, qnum, keysym, false)
    }

    /** Taps the spacing form of [accent]. Returns false if the accent has none, and sends nothing then. */
    private fun flushAccent(accent: Int): Boolean {
        val keysym = UnicodeKeysym.spacingAccent(accent)
        if (keysym == 0) return false
        tapKeysym(keysym)
        return true
    }

    /**
     * Meta state for the character lookup. Ctrl, Meta, Left Alt, Sym and Function do not change the
     * character (Ctrl+C is 'c', with Control_L sent separately). Shift, Caps Lock, Num Lock and Alt
     * (Right Alt is AltGr) stay, as Android passes them to KeyEvent.getUnicodeChar().
     */
    private fun lookupMeta(metaState: Int): Int = metaState and (
        KeyEvent.META_CTRL_MASK or KeyEvent.META_META_MASK or KeyEvent.META_ALT_LEFT_ON or
            KeyEvent.META_SYM_ON or KeyEvent.META_FUNCTION_ON
        ).inv()

    /** Id of the physical key: its scan code, or a key-code based id when the event has no scan code. */
    private fun systemKeyId(k: KeyInput): Int = if (k.scanCode > 0) k.scanCode else 0x10000 + k.keyCode

    /** Id for a synthetic tap, kept above the scan codes and the key-code ids. */
    private fun syntheticId(keysym: Int): Int = SYNTHETIC_ID_BASE + (keysym and 0xffff)

    private companion object {
        const val SYNTHETIC_ID_BASE = 0x30000
        const val SPACE = 0x20
        const val QNUM_CONTROL_L = 0x1d
        const val QNUM_ALT_L = 0x38
        const val QNUM_CAPS_LOCK = 0x3a
        const val QNUM_NUM_LOCK = 0x45
        const val QNUM_DELETE = 0xd3

        /** Ctrl, Shift, Alt and Meta; Caps Lock, Num Lock and Scroll Lock do not count. */
        val MODIFIER_MASK = KeyEvent.META_SHIFT_MASK or KeyEvent.META_CTRL_MASK or
            KeyEvent.META_ALT_MASK or KeyEvent.META_META_MASK

        /** Keys the phone handles itself: never sent, never consumed. */
        val PHONE_KEYS: Set<Int> = setOf(
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_MUTE,
            KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_APP_SWITCH, KeyEvent.KEYCODE_SLEEP, KeyEvent.KEYCODE_WAKEUP,
            KeyEvent.KEYCODE_BRIGHTNESS_UP, KeyEvent.KEYCODE_BRIGHTNESS_DOWN,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_STOP, KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS,
            KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
            KeyEvent.KEYCODE_MEDIA_CLOSE, KeyEvent.KEYCODE_MEDIA_EJECT, KeyEvent.KEYCODE_MEDIA_RECORD,
            KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK, KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD,
            KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD, KeyEvent.KEYCODE_MEDIA_STEP_FORWARD,
            KeyEvent.KEYCODE_MEDIA_STEP_BACKWARD, KeyEvent.KEYCODE_MEDIA_TOP_MENU,
        )
    }
}

/** [CharMap] over a device's [KeyCharacterMap]. */
private class AndroidCharMap(private val kcm: KeyCharacterMap) : CharMap {
    override fun get(keyCode: Int, metaState: Int): Int = kcm.get(keyCode, metaState)
    override fun deadChar(accent: Int, c: Int): Int = KeyCharacterMap.getDeadChar(accent, c)
    override val hasAltGr: Boolean = probeAltGr(kcm)
}

/** Keys whose character Right Alt can change: letters, digits and punctuation. */
private val ALTGR_PROBE_KEYS: List<Int> =
    (KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z).toList() +
        (KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9).toList() +
        listOf(
            KeyEvent.KEYCODE_GRAVE, KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_EQUALS,
            KeyEvent.KEYCODE_LEFT_BRACKET, KeyEvent.KEYCODE_RIGHT_BRACKET, KeyEvent.KEYCODE_BACKSLASH,
            KeyEvent.KEYCODE_SEMICOLON, KeyEvent.KEYCODE_APOSTROPHE, KeyEvent.KEYCODE_SLASH,
            KeyEvent.KEYCODE_COMMA, KeyEvent.KEYCODE_PERIOD, KeyEvent.KEYCODE_AT,
            KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_STAR, KeyEvent.KEYCODE_POUND,
        )

/** True if Right Alt (AltGr) gives a different printable character for some probe key. */
private fun probeAltGr(kcm: KeyCharacterMap): Boolean = ALTGR_PROBE_KEYS.any { keyCode ->
    val plain = kcm.get(keyCode, 0)
    val altGr = kcm.get(keyCode, KeyEvent.META_ALT_RIGHT_ON or KeyEvent.META_ALT_ON)
    altGr != 0 && altGr != plain && (altGr and COMBINING_ACCENT) == 0 && altGr >= 0x20
}
