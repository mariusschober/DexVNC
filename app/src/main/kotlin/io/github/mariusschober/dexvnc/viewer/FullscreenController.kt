package io.github.mariusschober.dexvnc.viewer

import android.app.Activity
import android.os.OutcomeReceiver
import android.util.Log
import android.view.WindowInsets
import android.view.WindowInsetsController

/**
 * True fullscreen in DeX / desktop windowing: a freeform window keeps its header
 * bar even in immersive mode, so we ask the system to make the task fullscreen
 * (`requestFullscreenMode`, API 34+; the docs ask for it to follow user input) and hide the bars.
 */
class FullscreenController(private val activity: Activity) {
    var isFullscreen = false
        private set

    fun toggle() = if (isFullscreen) exit() else enter()

    fun enter() {
        isFullscreen = true
        Log.i(TAG, "fullscreen enter: multiWindow=${activity.isInMultiWindowMode}")
        if (activity.isInMultiWindowMode) {
            activity.requestFullscreenMode(Activity.FULLSCREEN_MODE_REQUEST_ENTER, callback("enter"))
        }
        activity.window.insetsController?.let {
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            it.hide(WindowInsets.Type.systemBars())
        }
    }

    fun exit() {
        isFullscreen = false
        activity.window.insetsController?.show(WindowInsets.Type.systemBars())
        activity.requestFullscreenMode(Activity.FULLSCREEN_MODE_REQUEST_EXIT, callback("exit"))
    }

    private fun callback(what: String) = object : OutcomeReceiver<Void, Throwable> {
        override fun onResult(result: Void?) {
            Log.i(TAG, "fullscreen $what: ok")
        }

        override fun onError(error: Throwable) {
            Log.w(TAG, "fullscreen $what refused: $error")
        }
    }

    private companion object {
        const val TAG = "DexVNC/Window"
    }
}
