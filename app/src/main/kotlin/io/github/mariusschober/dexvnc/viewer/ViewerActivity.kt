package io.github.mariusschober.dexvnc.viewer

import android.app.Activity
import android.app.ActivityOptions
import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.mariusschober.dexvnc.BuildConfig
import io.github.mariusschober.dexvnc.R
import io.github.mariusschober.dexvnc.data.AppSettingsStore
import io.github.mariusschober.dexvnc.data.ConnectionStores
import io.github.mariusschober.dexvnc.input.CursorIcons
import io.github.mariusschober.dexvnc.input.KeySink
import io.github.mariusschober.dexvnc.input.KeyTranslator
import io.github.mariusschober.dexvnc.input.PointerSink
import io.github.mariusschober.dexvnc.input.PointerTranslator
import io.github.mariusschober.dexvnc.net.WifiLowLatency
import io.github.mariusschober.dexvnc.session.NativeSession
import io.github.mariusschober.dexvnc.session.SessionService
import io.github.mariusschober.dexvnc.ssh.SshTunnel
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * The remote desktop window (docs/ARCHITECTURE.md §4–§6). Owns one
 * [NativeSession]; routes the physical keyboard to [KeyTranslator] and the mouse
 * (via [DesktopView]) to [PointerTranslator]; keeps DeX integration (shortcut
 * capture, fullscreen, back handling, foreground service, Wi-Fi lock) in step
 * with the window's focus and visibility.
 */
class ViewerActivity : Activity(), NativeSession.Listener, ViewerMenuActions {

    /** Where to connect; the password stays in memory only for reconnects. */
    private data class Target(
        val name: String,
        /** With [ssh]: the VNC server as seen from the SSH server, e.g. 127.0.0.1. */
        val host: String,
        val port: Int,
        val password: String?,
        val obfuscatedPassword: ByteArray?,
        val options: NativeSession.Options,
        val remoteResize: Boolean,
        val captureKeyboard: Boolean,
        /** The saved connection, 0 for a debug target: where a newly trusted host key goes. */
        val connectionId: Long = 0,
        val ssh: SshTunnel.Params? = null,
    )

    private val main = Handler(Looper.getMainLooper())
    private lateinit var frame: DesktopFrame
    private lateinit var desktop: DesktopView
    private lateinit var overlay: StatsOverlay
    private lateinit var status: TextView
    private lateinit var keys: KeyTranslator
    private lateinit var pointer: PointerTranslator
    private lateinit var clipboard: ClipboardBridge
    private lateinit var wifi: WifiLowLatency
    private lateinit var capture: ShortcutCapture
    private lateinit var fullscreen: FullscreenController

    private var session: NativeSession? = null
    private var tunnel: SshTunnel? = null
    /** Bumped by every teardown: a tunnel that opens after its attempt was abandoned is closed. */
    private var attempt = 0
    /** Opens tunnels one at a time, off the main thread (network and Keystore signing). */
    private val sshExecutor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "DexVNC-ssh").apply { isDaemon = true }
    }
    private var target: Target? = null
    private var state = 0
    private var everConnected = false
    private var userDisconnect = false
    private var reconnectAttempt = 0
    private var captureWanted = true
    private var statsVisible = false
    private var syncLocksPending = true
    private var availW = 0
    private var availH = 0
    private var backCallbackRegistered = false

    private val swallowBack = OnBackInvokedCallback { /* mouse BACK button: sent to the server as XF86Back */ }
    private val sendSize = Runnable {
        val t = target ?: return@Runnable
        if (t.remoteResize && availW > 0 && availH > 0) session?.requestDesktopSize(availW, availH)
    }
    private val reconnect = Runnable { connect() }

    // ------------------------------------------------------------------ lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        keys = KeyTranslator(KeySink { id, qnum, keysym, down -> session?.sendKey(id, qnum, keysym, down) })
        keys.onMenuKey = { showMenu() }
        pointer = PointerTranslator(object : PointerSink {
            override fun sendPointer(x: Int, y: Int, buttonMask: Int) {
                session?.sendPointer(x, y, buttonMask)
            }

            override fun sendKeysym(keysym: Int, down: Boolean) {
                session?.sendKey(SYNTHETIC_ID_BASE + (keysym and 0xffff), 0, keysym, down)
            }
        })
        clipboard = ClipboardBridge(this) { text -> session?.sendClipboardText(text) }
        wifi = WifiLowLatency(this)
        capture = ShortcutCapture(this)
        fullscreen = FullscreenController(this)

        frame = DesktopFrame(this)
        desktop = DesktopView(this, pointer)
        desktop.surfaceSink = { surface -> session?.setSurface(surface) }
        frame.addView(desktop)
        frame.desktop = desktop
        frame.onAvailableSize = { w, h ->
            availW = w
            availH = h
            main.removeCallbacks(sendSize)
            main.postDelayed(sendSize, RESIZE_DEBOUNCE_MS)
        }
        overlay = StatsOverlay(this).apply { visibility = View.GONE }
        frame.addView(overlay, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        status = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
        }
        frame.addView(status, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        setContentView(frame)

        statsVisible = AppSettingsStore.get(this).showStatsOnConnect
        SessionService.disconnectHandler = { main.post { disconnect() } }

        val t = resolveTarget(intent)
        if (t == null) {
            showStatus(getString(R.string.viewer_no_target))
            return
        }
        startTarget(t)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // singleTask: a new connection request replaces the current session.
        val t = resolveTarget(intent) ?: return
        if (t.host == target?.host && t.port == target?.port && state == NativeSession.STATE_CONNECTED) return
        teardownSession()
        startTarget(t)
    }

    /** A new destination: reconnect bookkeeping starts over. Reconnects reuse [connect]. */
    private fun startTarget(t: Target) {
        target = t
        captureWanted = t.captureKeyboard
        everConnected = false
        reconnectAttempt = 0
        connect()
    }

    override fun onStart() {
        super.onStart()
        session?.setUpdatesEnabled(true)
        if (AppSettingsStore.get(this).wifiLowLatency) wifi.acquire()
    }

    override fun onResume() {
        super.onResume()
        clipboard.start()
    }

    override fun onPause() {
        clipboard.stop()
        super.onPause()
    }

    override fun onStop() {
        session?.setUpdatesEnabled(false)
        wifi.release()
        super.onStop()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        SessionService.disconnectHandler = null
        teardownSession()
        sshExecutor.shutdown()
        SessionService.stop(this)
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            desktop.requestFocus()
            syncLocksPending = true
            if (captureWanted && state == NativeSession.STATE_CONNECTED) capture.enable()
            clipboard.onWindowFocusGained()
        } else {
            // Never leave keys or buttons stuck on the server (hard rule §1.4).
            keys.releaseAll()
            pointer.releaseAll()
            session?.releaseAllKeys()
            capture.disable()
        }
    }

    // ------------------------------------------------------------------ input

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val connected = state == NativeSession.STATE_CONNECTED
        if (connected && isKeyboard(event)) {
            if (syncLocksPending && event.action == KeyEvent.ACTION_DOWN && !isLockKey(event.keyCode)) {
                syncLocksPending = false
                keys.syncLocks(event.metaState)
            }
            if (keys.onKeyEvent(event)) return true
        }
        // A mouse back button also produces a synthetic KEYCODE_BACK: swallow it.
        if (event.keyCode == KeyEvent.KEYCODE_BACK && event.isFromSource(InputDevice.SOURCE_MOUSE)) return true
        if (!connected && event.action == KeyEvent.ACTION_UP) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> if (target != null) {
                    reconnectAttempt = 0
                    connect()
                    return true
                }
                KeyEvent.KEYCODE_ESCAPE -> {
                    finish()
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun isKeyboard(event: KeyEvent): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_KEYBOARD)) return false
        // A mouse's BACK/FORWARD buttons are handled by the pointer path.
        return !event.isFromSource(InputDevice.SOURCE_MOUSE)
    }

    private fun isLockKey(keyCode: Int) =
        keyCode == KeyEvent.KEYCODE_CAPS_LOCK || keyCode == KeyEvent.KEYCODE_NUM_LOCK || keyCode == KeyEvent.KEYCODE_SCROLL_LOCK

    // ------------------------------------------------------------------ session

    private fun resolveTarget(intent: Intent): Target? {
        val id = intent.getLongExtra(EXTRA_CONNECTION_ID, 0L)
        if (id != 0L) {
            val c = ConnectionStores.get(this).get(id) ?: return null
            return Target(
                name = c.name, host = c.host, port = c.port, password = c.password, obfuscatedPassword = null,
                options = NativeSession.Options(viewOnly = c.viewOnly, autoSelect = c.autoSelect, qualityLevel = c.qualityLevel),
                remoteResize = c.remoteResize, captureKeyboard = c.captureKeyboard, connectionId = c.id,
                ssh = if (c.sshEnabled) SshTunnel.Params(c.sshHost, c.sshPort, c.sshUser, c.sshHostKey, c.host, c.port) else null,
            )
        }
        // Debug builds only: direct connection for the scripted dev loop (scripts/deploy.sh).
        if (BuildConfig.DEBUG && intent.hasExtra(EXTRA_HOST)) {
            val host = intent.getStringExtra(EXTRA_HOST) ?: return null
            val port = intent.getIntExtra(EXTRA_PORT, 5900)
            val obf = intent.getStringExtra(EXTRA_PASSWORD_OBF_HEX)?.let(::hexToBytes)
            val ssh = intent.getStringExtra(EXTRA_SSH_HOST)?.let { sshHost ->
                SshTunnel.Params(
                    sshHost, intent.getIntExtra(EXTRA_SSH_PORT, 22), intent.getStringExtra(EXTRA_SSH_USER).orEmpty(),
                    intent.getStringExtra(EXTRA_SSH_HOSTKEY).orEmpty(), host, port,
                )
            }
            return Target(
                name = "$host:$port", host = host, port = port, password = null, obfuscatedPassword = obf,
                options = NativeSession.Options(), remoteResize = true, captureKeyboard = true, ssh = ssh,
            )
        }
        return null
    }

    private fun connect() {
        val t = target ?: return
        main.removeCallbacks(reconnect)
        teardownSession()
        userDisconnect = false
        val ssh = t.ssh
        if (ssh == null) {
            startNative(t, -1)
            return
        }
        showStatus(getString(R.string.viewer_ssh_connecting, ssh.host))
        val mine = attempt
        sshExecutor.execute {
            val result = runCatching { SshTunnel.open(ssh) }
            main.post {
                val opened = result.getOrNull()
                if (mine != attempt || isDestroyed) {
                    opened?.let(::closeInBackground)
                } else if (opened != null) {
                    tunnel = opened
                    startNative(t, opened.takeNativeFd())
                } else {
                    onTunnelFailed(t, ssh, result.exceptionOrNull())
                }
            }
        }
    }

    /** [tunnelFd] >= 0: RFB runs over the SSH tunnel's socket, which the native session then owns. */
    private fun startNative(t: Target, tunnelFd: Int) {
        val s = NativeSession(this)
        session = s
        desktop.holder.surface?.takeIf { it.isValid }?.let { s.setSurface(it) }
        showStatus(getString(R.string.viewer_connecting, t.name))
        s.connect(t.host, t.port, t.password, t.obfuscatedPassword, t.options, tunnelFd)
    }

    private fun teardownSession() {
        attempt++
        tunnel?.let(::closeInBackground)
        tunnel = null
        val s = session ?: return
        session = null
        capture.disable()
        unregisterBack()
        s.setSurface(null)
        s.disconnect()
        s.destroy()
        state = 0
    }

    /** JSch writes a channel close on disconnect: network I/O, not allowed on the main thread. */
    private fun closeInBackground(t: SshTunnel) {
        Thread({ t.close() }, "DexVNC-ssh-close").apply { isDaemon = true }.start()
    }

    private fun onTunnelFailed(t: Target, ssh: SshTunnel.Params, e: Throwable?) {
        Log.w(TAG, "SSH tunnel failed: $e")
        when (e) {
            // Not retried automatically: each needs a decision or a fix on the server.
            is SshTunnel.Failure.UnknownHostKey -> askTrust(t, ssh, e.fingerprint)
            is SshTunnel.Failure.HostKeyChanged ->
                showStatus(getString(R.string.viewer_ssh_host_changed, ssh.host, e.expected, e.actual))
            is SshTunnel.Failure.AuthRejected -> showStatus(getString(R.string.viewer_ssh_auth_rejected, ssh.user))
            is SshTunnel.Failure.ForwardRefused ->
                showStatus(getString(R.string.viewer_ssh_forward_refused, "${t.host}:${t.port}"))
            else -> connectionLost(getString(R.string.viewer_ssh_failed, e?.message ?: e?.javaClass?.simpleName.orEmpty()))
        }
    }

    /**
     * Trust on first use: show the presented fingerprint and pin it only on an explicit
     * yes. The pin goes to the saved connection, so later connects check it silently.
     */
    private fun askTrust(t: Target, ssh: SshTunnel.Params, fingerprint: String) {
        showStatus(getString(R.string.viewer_ssh_connecting, ssh.host))
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.viewer_ssh_trust_title)
            .setMessage(getString(R.string.viewer_ssh_trust_message, "${ssh.user}@${ssh.host}:${ssh.port}", fingerprint))
            .setPositiveButton(R.string.viewer_ssh_trust_ok) { _, _ ->
                if (t.connectionId != 0L) {
                    val store = ConnectionStores.get(this)
                    store.get(t.connectionId)?.let { store.save(it.copy(sshHostKey = fingerprint)) }
                }
                if (target === t) {
                    target = t.copy(ssh = ssh.copy(pinnedHostKey = fingerprint))
                    connect()
                }
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> showStatus(getString(R.string.viewer_ssh_trust_cancelled)) }
            .setOnCancelListener { showStatus(getString(R.string.viewer_ssh_trust_cancelled)) }
            .show()
    }

    override fun onState(state: Int, message: String?) {
        this.state = state
        val t = target
        when (state) {
            NativeSession.STATE_CONNECTING -> showStatus(getString(R.string.viewer_connecting, t?.name ?: ""))
            NativeSession.STATE_AUTHENTICATING -> showStatus(getString(R.string.viewer_authenticating))
            NativeSession.STATE_CONNECTED -> {
                // Only the first connect of a target: a reconnect keeps whatever the user chose with F8.
                val firstConnect = !everConnected
                everConnected = true
                if (firstConnect && !fullscreen.isFullscreen && AppSettingsStore.get(this).startFullscreen) {
                    fullscreen.enter()
                }
                reconnectAttempt = 0
                hideStatus()
                registerBack()
                desktop.requestFocus()
                if (captureWanted && hasWindowFocus()) capture.enable()
                overlay.visibility = if (statsVisible) View.VISIBLE else View.GONE
                main.post(sendSize)
                SessionService.start(this, t?.name ?: "")
            }
            NativeSession.STATE_AUTH_FAILED -> {
                // Never retry automatically: repeated failures blacklist the client address.
                endSession()
                val blocked = message?.contains("Too many security failures") == true
                showStatus(if (blocked) getString(R.string.viewer_blocked) else getString(R.string.viewer_auth_failed, message ?: ""))
            }
            NativeSession.STATE_DISCONNECTED, NativeSession.STATE_ERROR -> {
                endSession()
                if (userDisconnect) return
                connectionLost(message)
            }
        }
    }

    /** Lost or could not reach the server: back off and retry if the user wants that. */
    private fun connectionLost(message: String?) {
        val settings = AppSettingsStore.get(this)
        if (settings.autoReconnect && everConnected && reconnectAttempt < MAX_RECONNECTS) {
            val delay = RECONNECT_BASE_MS shl reconnectAttempt
            reconnectAttempt++
            showStatus(getString(R.string.viewer_reconnecting, message ?: getString(R.string.viewer_connection_lost), delay / 1000))
            main.postDelayed(reconnect, delay)
        } else {
            showStatus(getString(R.string.viewer_disconnected, message ?: getString(R.string.viewer_connection_lost)))
        }
    }

    /** The native side is gone: drop input state and DeX hooks, keep the window. */
    private fun endSession() {
        capture.disable()
        unregisterBack()
        keys.releaseAll()
        SessionService.stop(this)
    }

    override fun onDesktopSize(width: Int, height: Int) {
        frame.setFramebufferSize(width, height)
        desktop.setFramebufferSize(width, height)
    }

    override fun onCursor(argb: IntArray?, width: Int, height: Int, hotX: Int, hotY: Int) {
        desktop.setRemoteCursor(CursorIcons.create(this, argb, width, height, hotX, hotY))
    }

    override fun onClipboardText(text: String) = clipboard.onServerText(text)

    override fun onBell() {}

    override fun onLedState(capsLock: Boolean, numLock: Boolean, scrollLock: Boolean) =
        keys.onServerLedState(capsLock, numLock, scrollLock)

    override fun onStats(stats: FloatArray) {
        if (statsVisible) overlay.update(stats, capture.mode)
    }

    // ------------------------------------------------------------------ F8 menu

    private fun showMenu() {
        ViewerMenu.show(this, ViewerMenuState(fullscreen.isFullscreen, capture.active, capture.mode, statsVisible), this)
    }

    override fun toggleFullscreen() = fullscreen.toggle()

    override fun toggleKeyboardCapture() {
        captureWanted = !capture.active
        if (captureWanted) capture.enable() else capture.disable()
    }

    override fun sendCtrlAltDel() = keys.sendCtrlAltDel()

    override fun sendF8() = keys.tapKeysym(XK_F8)

    override fun toggleStats() {
        statsVisible = !statsVisible
        overlay.visibility = if (statsVisible) View.VISIBLE else View.GONE
    }

    override fun runLatencyTest() {
        if (!statsVisible) toggleStats()
        session?.startLatencyTest()
    }

    override fun refresh() {
        session?.refreshFull()
    }

    override fun disconnect() {
        userDisconnect = true
        teardownSession()
        finish()
    }

    // ------------------------------------------------------------------ helpers

    private fun registerBack() {
        if (backCallbackRegistered) return
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, swallowBack)
        backCallbackRegistered = true
    }

    private fun unregisterBack() {
        if (!backCallbackRegistered) return
        onBackInvokedDispatcher.unregisterOnBackInvokedCallback(swallowBack)
        backCallbackRegistered = false
    }

    private fun showStatus(text: String) {
        status.text = text
        status.visibility = View.VISIBLE
        Log.i(TAG, text)
    }

    private fun hideStatus() {
        status.visibility = View.GONE
    }

    companion object {
        private const val TAG = "DexVNC/Viewer"
        private const val RESIZE_DEBOUNCE_MS = 200L
        private const val RECONNECT_BASE_MS = 1000L
        private const val MAX_RECONNECTS = 5
        private const val SYNTHETIC_ID_BASE = 0x40000
        private const val XK_F8 = 0xffc5

        /** Long: id of a saved Connection (ConnectionStores). */
        const val EXTRA_CONNECTION_ID = "connection_id"
        /** Debug builds only: direct host/port and an obfuscated (vncpasswd format) password as hex. */
        const val EXTRA_HOST = "host"
        const val EXTRA_PORT = "port"
        const val EXTRA_PASSWORD_OBF_HEX = "password_obf_hex"
        /** Debug builds only: reach [EXTRA_HOST]:[EXTRA_PORT] through SSH (host as seen from the SSH server). */
        const val EXTRA_SSH_HOST = "ssh_host"
        const val EXTRA_SSH_PORT = "ssh_port"
        const val EXTRA_SSH_USER = "ssh_user"
        /** "SHA256:…"; empty or absent: the viewer asks to trust the presented key. */
        const val EXTRA_SSH_HOSTKEY = "ssh_hostkey"

        fun start(from: Activity, connectionId: Long) =
            start(from, Bundle().apply { putLong(EXTRA_CONNECTION_ID, connectionId) })

        /**
         * Starts the viewer in its own task (own taskAffinity, so it gets a window of its own
         * in DeX instead of the launcher's). When [from] sits in a desktop window, the new
         * task gets the display's usable area as launch bounds, i.e. it opens maximized:
         * One UI 9 DeX refuses requestFullscreenMode, and launch bounds are the public way
         * to size a new desktop window. Android ignores them outside freeform windowing.
         */
        fun start(from: Activity, extras: Bundle?) {
            val intent = Intent(from, ViewerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            extras?.let(intent::putExtras)
            from.startActivity(intent, maximizedLaunchOptions(from))
        }

        private fun maximizedLaunchOptions(from: Activity): Bundle? {
            if (!from.isInMultiWindowMode) return null
            val metrics = from.windowManager.maximumWindowMetrics
            // Taskbar and status bar only: the caption bar is drawn inside the window's bounds.
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.navigationBars() or WindowInsets.Type.statusBars()
            )
            val b = metrics.bounds
            val bounds = Rect(b.left + insets.left, b.top + insets.top, b.right - insets.right, b.bottom - insets.bottom)
            Log.i(TAG, "launch bounds $bounds in ${b.width()}x${b.height()} (insets $insets)")
            return ActivityOptions.makeBasic().setLaunchBounds(bounds).toBundle()
        }

        private fun hexToBytes(hex: String): ByteArray? {
            val clean = hex.trim()
            if (clean.length % 2 != 0 || clean.any { Character.digit(it, 16) < 0 }) return null
            return ByteArray(clean.length / 2) { i -> clean.substring(2 * i, 2 * i + 2).toInt(16).toByte() }
        }
    }
}
