package io.github.mariusschober.dexvnc.viewer

import android.app.Activity

/** Actions offered by the F8 viewer menu. Implemented by ViewerActivity. */
interface ViewerMenuActions {
    fun toggleFullscreen()
    fun toggleKeyboardCapture()
    fun sendCtrlAltDel()
    fun sendF8()
    fun toggleStats()
    fun runLatencyTest()
    fun refresh()
    fun disconnect()
}

data class ViewerMenuState(
    val fullscreen: Boolean,
    val captureActive: Boolean,
    /** Human-readable capture mechanism, e.g. "Android keyboard capture", "Samsung meta keys", "none". */
    val captureMode: String,
    val statsVisible: Boolean,
)

/** OWNER: overlay/menu agent (STUB). Keyboard-navigable dialog (arrows/Enter/Esc) and mouse-clickable. */
object ViewerMenu {
    fun show(activity: Activity, state: ViewerMenuState, actions: ViewerMenuActions) {}
}
