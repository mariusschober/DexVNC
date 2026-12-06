package io.github.mariusschober.dexvnc.input

import android.view.KeyEvent

/**
 * Translates Android hardware-keyboard [KeyEvent]s into RFB key events (keysym + qnum).
 * Specification: docs/ARCHITECTURE.md §5 "Keyboard". OWNER: keyboard agent (STUB).
 */
class KeyTranslator(private val sink: KeySink) {

    /** Invoked (instead of sending anything) when F8 is pressed without modifiers. */
    var onMenuKey: (() -> Unit)? = null

    /** Returns true if the event was consumed (sent to the server or deliberately swallowed). */
    fun onKeyEvent(event: KeyEvent): Boolean = false

    /** Releases every key currently held down (window focus lost, disconnect). */
    fun releaseAll() {}

    /** Lock LED state reported by the server. */
    fun onServerLedState(capsLock: Boolean, numLock: Boolean, scrollLock: Boolean) {}

    /** Called on window focus gain with the current local meta state, to sync Caps/Num lock with the server. */
    fun syncLocks(localMetaState: Int) {}

    /** Sends a press+release of [keysym] (used by the viewer menu, e.g. "Send F8"). */
    fun tapKeysym(keysym: Int) {}

    /** Sends Ctrl+Alt+Delete. */
    fun sendCtrlAltDel() {}
}
