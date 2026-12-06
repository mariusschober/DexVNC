package io.github.mariusschober.dexvnc.session

import android.os.Handler
import android.os.Looper
import android.view.Surface

/**
 * JNI facade over the native TigerVNC-based session (libdexvnc.so).
 *
 * Contract (see docs/ARCHITECTURE.md §3):
 * - Every `send*`/control method only enqueues a command for the native protocol thread
 *   and returns immediately; it is safe to call from the UI thread.
 * - Listener callbacks are always delivered on the main thread.
 */
class NativeSession(private val listener: Listener) {

    interface Listener {
        fun onState(state: Int, message: String?)
        fun onDesktopSize(width: Int, height: Int)
        /** [argb] holds non-premultiplied ARGB_8888 pixels, or null when the remote cursor is hidden. */
        fun onCursor(argb: IntArray?, width: Int, height: Int, hotX: Int, hotY: Int)
        fun onClipboardText(text: String)
        fun onBell()
        fun onLedState(capsLock: Boolean, numLock: Boolean, scrollLock: Boolean)
        fun onStats(stats: FloatArray)
    }

    data class Options(
        val viewOnly: Boolean = false,
        val autoSelect: Boolean = true,
        val qualityLevel: Int = 8,
        val compressLevel: Int = 2,
        val sharedSession: Boolean = true,
    )

    private val main = Handler(Looper.getMainLooper())
    private var handle: Long = nativeCreate()
    private val statsBuffer = FloatArray(STAT_COUNT)
    private val statsTick = object : Runnable {
        override fun run() {
            if (handle == 0L) return
            nativePollStats(handle, statsBuffer)
            listener.onStats(statsBuffer.copyOf())
            main.postDelayed(this, 1000)
        }
    }

    /**
     * Connects to [host]:[port], or, when [tunnelFd] >= 0, speaks RFB over that already
     * connected socket (the SSH tunnel; [host] is then only the server name). The native
     * session takes ownership of [tunnelFd] in every case, also when it refuses to start.
     */
    fun connect(
        host: String, port: Int, password: String?, obfuscatedPassword: ByteArray?, options: Options,
        tunnelFd: Int = -1,
    ) {
        check(handle != 0L) { "session destroyed" }
        nativeConnect(
            handle, host, port, password, obfuscatedPassword,
            options.viewOnly, options.autoSelect, options.qualityLevel, options.compressLevel, options.sharedSession,
            tunnelFd,
        )
        main.removeCallbacks(statsTick)
        main.postDelayed(statsTick, 1000)
    }

    fun disconnect() { if (handle != 0L) nativeDisconnect(handle) }

    /** Releases native resources. The session cannot be used afterwards. */
    fun destroy() {
        main.removeCallbacks(statsTick)
        if (handle != 0L) { nativeDestroy(handle); handle = 0L }
    }

    fun setSurface(surface: Surface?) { if (handle != 0L) nativeSetSurface(handle, surface) }
    fun sendPointer(x: Int, y: Int, buttonMask: Int) { if (handle != 0L) nativeSendPointer(handle, x, y, buttonMask) }
    fun sendKey(systemKeyId: Int, qnum: Int, keysym: Int, down: Boolean) {
        if (handle != 0L) nativeSendKey(handle, systemKeyId, qnum, keysym, down)
    }
    fun releaseAllKeys() { if (handle != 0L) nativeReleaseAllKeys(handle) }
    fun requestDesktopSize(width: Int, height: Int) { if (handle != 0L) nativeRequestDesktopSize(handle, width, height) }
    fun sendClipboardText(text: String) { if (handle != 0L) nativeSendClipboard(handle, text) }
    fun setUpdatesEnabled(enabled: Boolean) { if (handle != 0L) nativeSetUpdatesEnabled(handle, enabled) }
    fun refreshFull() { if (handle != 0L) nativeRefresh(handle) }
    fun startLatencyTest() { if (handle != 0L) nativeLatencyTest(handle) }

    // ---- called from native threads; marshal to main ----
    /** Runs [block] on the main thread unless this session was destroyed in the meantime. */
    private inline fun deliver(crossinline block: () -> Unit) {
        main.post { if (handle != 0L) block() }
    }
    @Suppress("unused") private fun onNativeState(state: Int, message: String?) { deliver { listener.onState(state, message) } }
    @Suppress("unused") private fun onNativeDesktopSize(w: Int, h: Int) { deliver { listener.onDesktopSize(w, h) } }
    @Suppress("unused") private fun onNativeCursor(argb: IntArray?, w: Int, h: Int, hx: Int, hy: Int) {
        deliver { listener.onCursor(argb, w, h, hx, hy) }
    }
    @Suppress("unused") private fun onNativeClipboard(text: String) { deliver { listener.onClipboardText(text) } }
    @Suppress("unused") private fun onNativeBell() { deliver { listener.onBell() } }
    @Suppress("unused") private fun onNativeLed(caps: Boolean, num: Boolean, scroll: Boolean) {
        deliver { listener.onLedState(caps, num, scroll) }
    }

    private external fun nativeCreate(): Long
    private external fun nativeDestroy(h: Long)
    private external fun nativeConnect(
        h: Long, host: String, port: Int, password: String?, obfuscatedPassword: ByteArray?,
        viewOnly: Boolean, autoSelect: Boolean, quality: Int, compress: Int, shared: Boolean,
        tunnelFd: Int,
    )
    private external fun nativeDisconnect(h: Long)
    private external fun nativeSetSurface(h: Long, surface: Surface?)
    private external fun nativeSendPointer(h: Long, x: Int, y: Int, mask: Int)
    private external fun nativeSendKey(h: Long, systemKeyId: Int, qnum: Int, keysym: Int, down: Boolean)
    private external fun nativeReleaseAllKeys(h: Long)
    private external fun nativeRequestDesktopSize(h: Long, w: Int, hh: Int)
    private external fun nativeSendClipboard(h: Long, text: String)
    private external fun nativeSetUpdatesEnabled(h: Long, enabled: Boolean)
    private external fun nativeRefresh(h: Long)
    private external fun nativeLatencyTest(h: Long)
    private external fun nativePollStats(h: Long, out: FloatArray)

    companion object {
        init { System.loadLibrary("dexvnc") }

        const val STATE_CONNECTING = 1
        const val STATE_AUTHENTICATING = 2
        const val STATE_CONNECTED = 3
        const val STATE_DISCONNECTED = 4
        const val STATE_AUTH_FAILED = 5
        const val STATE_ERROR = 6

        // Indices into the stats array delivered by Listener.onStats (~1 Hz).
        const val STAT_FPS = 0            // frames presented per second
        const val STAT_UPS = 1            // framebuffer updates per second
        const val STAT_KBPS = 2           // received kbit/s
        const val STAT_RECTS = 3          // rects per second
        const val STAT_DECODE_P50 = 4     // ms, update start→end
        const val STAT_DECODE_P95 = 5
        const val STAT_PRESENT_P50 = 6    // ms, window lock→post
        const val STAT_PRESENT_P95 = 7
        const val STAT_INPUT_US = 8       // µs, avg enqueue→socket write
        const val STAT_RTT_MS = 9         // ms, fence probe round trip
        const val STAT_QUALITY = 10       // JPEG quality level in use (-1 = lossless)
        const val STAT_ENCODING = 11      // RFB encoding number in use
        const val STAT_FB_W = 12
        const val STAT_FB_H = 13
        const val STAT_BW_MBPS = 14       // AutoSelect bandwidth estimate, Mbit/s
        const val STAT_LATENCY_P50 = 15   // ms, last latency test (key → presented damage)
        const val STAT_LATENCY_P95 = 16
        const val STAT_COUNT = 17
    }
}
