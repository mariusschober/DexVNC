package io.github.mariusschober.dexvnc.viewer

import android.app.Activity
import android.content.ComponentName
import android.util.Log
import android.view.WindowManager

/**
 * Lets the viewer window receive system shortcuts (Alt+Tab, Meta, Alt+F4 …) so
 * they reach the remote desktop instead of DeX. docs/ARCHITECTURE.md §5.
 *
 * 1. Android 16 QPR2+ `WindowManager.LayoutParams.setKeyboardCaptureEnabled`
 *    (permission CAPTURE_KEYBOARD, normal level). The user can always escape by
 *    long-pressing Esc; the F8 menu also releases it.
 * 2. Samsung `SemWindowManager.requestMetaKeyEvent` on older One UI.
 *
 * Both are looked up reflectively (documented platform shim, CLAUDE.md): the
 * first is newer than our compileSdk, the second is Samsung-only.
 */
class ShortcutCapture(private val activity: Activity) {
    /** Human-readable mechanism in use, shown in the stats overlay and menu. */
    var mode: String = MODE_NONE
        private set
    val active: Boolean get() = mode != MODE_NONE

    fun enable() {
        if (active) return
        mode = when {
            setAndroidCapture(true) -> MODE_ANDROID
            setSamsungMetaKeys(true) -> MODE_SAMSUNG
            else -> MODE_NONE
        }
        Log.i(TAG, "keyboard capture: $mode")
    }

    fun disable() {
        when (mode) {
            MODE_ANDROID -> setAndroidCapture(false)
            MODE_SAMSUNG -> setSamsungMetaKeys(false)
        }
        if (active) Log.i(TAG, "keyboard capture released")
        mode = MODE_NONE
    }

    private fun setAndroidCapture(on: Boolean): Boolean = try {
        val lp = activity.window.attributes
        WindowManager.LayoutParams::class.java
            .getMethod("setKeyboardCaptureEnabled", Boolean::class.javaPrimitiveType)
            .invoke(lp, on)
        activity.window.attributes = lp
        true
    } catch (_: NoSuchMethodException) {
        false
    } catch (t: Throwable) {
        Log.w(TAG, "setKeyboardCaptureEnabled($on) failed: $t")
        false
    }

    private fun setSamsungMetaKeys(on: Boolean): Boolean = try {
        val cls = Class.forName("com.samsung.android.view.SemWindowManager")
        val instance = cls.getMethod("getInstance").invoke(null)
        cls.getMethod("requestMetaKeyEvent", ComponentName::class.java, Boolean::class.javaPrimitiveType)
            .invoke(instance, activity.componentName, on)
        true
    } catch (_: ClassNotFoundException) {
        false
    } catch (t: Throwable) {
        Log.w(TAG, "requestMetaKeyEvent($on) failed: $t")
        false
    }

    companion object {
        private const val TAG = "DexVNC/Capture"
        const val MODE_NONE = "none"
        const val MODE_ANDROID = "Android keyboard capture"
        const val MODE_SAMSUNG = "Samsung meta keys"
    }
}
