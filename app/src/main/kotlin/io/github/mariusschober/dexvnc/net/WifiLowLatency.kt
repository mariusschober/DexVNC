package io.github.mariusschober.dexvnc.net

import android.content.Context

/** Holds WIFI_MODE_FULL_LOW_LATENCY while the viewer is visible. OWNER: overlay/menu agent (STUB). */
class WifiLowLatency(context: Context) {
    val isHeld: Boolean get() = false
    fun acquire() {}
    fun release() {}
}
