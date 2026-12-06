package io.github.mariusschober.dexvnc.viewer

import android.content.Context

/**
 * Two-way text clipboard sync between Android and the remote desktop.
 * OWNER: overlay/menu agent (STUB).
 */
class ClipboardBridge(context: Context, private val sendToServer: (String) -> Unit) {
    /** Start listening for local clipboard changes (only delivered while the app has focus). */
    fun start() {}
    fun stop() {}
    /** Text arrived from the server: put it on the Android clipboard (skip if unchanged). */
    fun onServerText(text: String) {}
    /** Window regained focus: if the local clipboard changed since the last sync, send it. */
    fun onWindowFocusGained() {}
}
