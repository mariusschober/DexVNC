package io.github.mariusschober.dexvnc.net

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log

/**
 * Holds a Wi-Fi lock in `WIFI_MODE_FULL_LOW_LATENCY` while the viewer is visible.
 *
 * Android honours low-latency mode only while the app is in the foreground with the screen on, so the
 * lock does nothing in the background. It is still held there, which is harmless.
 *
 * The lock is not reference-counted: [acquire] and [release] are idempotent. Main thread only.
 */
class WifiLowLatency(context: Context) {

    private val wifiManager: WifiManager? =
        context.applicationContext.getSystemService(WifiManager::class.java)
    private var lock: WifiManager.WifiLock? = null

    /** True while the lock is held. */
    val isHeld: Boolean
        get() = lock?.isHeld == true

    fun acquire() {
        if (isHeld) return
        val manager = wifiManager
        if (manager == null) {
            Log.w(TAG, "no WifiManager; low-latency lock skipped")
            return
        }
        try {
            val wifiLock = lock ?: manager.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, LOCK_TAG)
                .also { it.setReferenceCounted(false); lock = it }
            wifiLock.acquire()
        } catch (e: SecurityException) {
            Log.w(TAG, "Wi-Fi low-latency lock refused: ${e.javaClass.simpleName}")
        }
    }

    fun release() {
        val wifiLock = lock ?: return
        if (!wifiLock.isHeld) return
        try {
            wifiLock.release()
        } catch (e: SecurityException) {
            Log.w(TAG, "Wi-Fi low-latency lock release refused: ${e.javaClass.simpleName}")
        }
    }

    private companion object {
        const val TAG = "DexVNC/WifiLock"
        const val LOCK_TAG = "DexVNC:lowlatency"
    }
}
