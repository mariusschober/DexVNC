package io.github.mariusschober.dexvnc.viewer

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.Log

/**
 * Two-way text clipboard sync between Android and the remote desktop. Text only, capped at
 * [ClipboardSyncState.MAX_BYTES] in both directions. Main thread only.
 *
 * Android reports local clipboard changes only while the app has focus (Android 10+), so
 * [onWindowFocusGained] re-reads the clipboard to catch a copy made in another DeX window.
 * Clipboard contents are never logged, only lengths.
 */
class ClipboardBridge(context: Context, private val sendToServer: (String) -> Unit) {

    private val appContext = context.applicationContext
    private val clipboard = appContext.getSystemService(ClipboardManager::class.java)
    private val sync = ClipboardSyncState()
    private val localListener = ClipboardManager.OnPrimaryClipChangedListener { checkLocal() }
    private var listening = false

    /** Start listening for local clipboard changes (only delivered while the app has focus). Idempotent. */
    fun start() {
        if (listening) return
        clipboard.addPrimaryClipChangedListener(localListener)
        listening = true
    }

    /** Stop listening. Idempotent. */
    fun stop() {
        if (!listening) return
        clipboard.removePrimaryClipChangedListener(localListener)
        listening = false
    }

    /** Text arrived from the server: put it on the Android clipboard (skip if unchanged). */
    fun onServerText(text: String) {
        val capped = sync.truncate(text)
        if (!sync.shouldApplyRemote(capped)) return
        clipboard.setPrimaryClip(ClipData.newPlainText(LABEL, capped))
        Log.d(TAG, "clipboard from server: ${capped.length} chars")
    }

    /** Window regained focus: if the local clipboard changed since the last sync, send it. */
    fun onWindowFocusGained() {
        checkLocal()
    }

    private fun checkLocal() {
        val text = readLocalText() ?: return
        val capped = sync.truncate(text)
        if (sync.shouldSendLocal(capped)) {
            Log.d(TAG, "clipboard to server: ${capped.length} chars")
            sendToServer(capped)
        }
    }

    /**
     * Text of the first clip item. coerceToText covers non-text items (URIs, intents) and returns their
     * string form without opening any content.
     */
    private fun readLocalText(): String? {
        val clip = clipboard.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        return clip.getItemAt(0).coerceToText(appContext)?.toString()
    }

    private companion object {
        const val TAG = "DexVNC/Clipboard"
        const val LABEL = "DexVNC"
    }
}
