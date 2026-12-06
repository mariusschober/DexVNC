package io.github.mariusschober.dexvnc.viewer

import android.app.Activity
import android.app.ActivityOptions
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Rect
import android.net.ConnectivityManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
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
import io.github.mariusschober.dexvnc.ssh.SshKeys
import io.github.mariusschober.dexvnc.ssh.SshTunnel
import io.github.mariusschober.dexvnc.ui.design.ConnectionLook
import io.github.mariusschober.dexvnc.ui.design.DialogLook
import io.github.mariusschober.dexvnc.ui.launcher.ConnectionEditActivity
import io.github.mariusschober.dexvnc.viewer.StatusPanel.Action
import io.github.mariusschober.dexvnc.viewer.StatusPanel.Key
import io.github.mariusschober.dexvnc.viewer.StatusPanel.Model
import io.github.mariusschober.dexvnc.viewer.StatusPanel.Tone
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
        /** Where it is, in words (ConnectionLook.address): under the name on the status screen and in the F8 menu. */
        val address: String,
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

    /** The address under the name, unless the name already is the address. */
    private val Target.subtitle: String get() = address.takeIf { it != name }.orEmpty()

    private val main = Handler(Looper.getMainLooper())
    private lateinit var frame: DesktopFrame
    private lateinit var desktop: DesktopView
    private lateinit var overlay: StatsOverlay
    private lateinit var panel: StatusPanel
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
    /** Re-renders a status screen with a countdown once a second; replaced by every new screen. */
    private var ticker: Runnable? = null
    /** Key rejected by the SSH server: once copied, "Try again" becomes the main action. */
    private var keyCopied = false
    /** elapsedRealtime when a server that said "Too many security failures" accepts one try again. */
    private var blockedUntil = 0L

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
        val statusView = layoutInflater.inflate(R.layout.viewer_status, frame, false)
        frame.addView(statusView, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        panel = StatusPanel(statusView)
        setContentView(frame)

        statsVisible = AppSettingsStore.get(this).showStatsOnConnect
        // The notification's Disconnect is already a deliberate choice: no confirmation.
        SessionService.disconnectHandler = { main.post { disconnectNow() } }

        val t = resolveTarget(intent)
        if (t == null) {
            showNoTarget()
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
        panel.setComputer(t.name, t.connectionId)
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
        // Not connected: the status screen's keys (Enter, Esc, letters) trigger its buttons.
        if (!connected && panel.handleKey(event)) return true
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
                name = c.name, address = ConnectionLook.address(this, c),
                host = c.host, port = c.port, password = c.password, obfuscatedPassword = null,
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
                name = "$host:$port", address = ssh?.let { "${it.user}@${it.host}" } ?: "$host:$port",
                host = host, port = port, password = null, obfuscatedPassword = obf,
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
        showConnecting(Stage.TUNNEL)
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
        showConnecting(Stage.REACH)
        s.connect(t.host, t.port, t.password, t.obfuscatedPassword, t.options, tunnelFd)
    }

    private fun teardownSession() {
        attempt++
        stopTicker()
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
            is SshTunnel.Failure.UnknownHostKey -> showTrust(t, ssh, e.fingerprint)
            is SshTunnel.Failure.HostKeyChanged -> showHostKeyChanged(ssh, e.expected, e.actual)
            is SshTunnel.Failure.AuthRejected -> {
                keyCopied = false
                showKeyRejected(ssh)
            }
            is SshTunnel.Failure.ForwardRefused -> showForwardRefused(t, ssh, e)
            else -> {
                val raw = e?.cause?.message ?: e?.message ?: e?.javaClass?.simpleName.orEmpty()
                val problem = if (isOffline()) Problem.OFFLINE else ConnectionProblems.classifySsh(e)
                if (everConnected && problem != Problem.NOT_FOUND) {
                    connectionLost(Problem.DROPPED, raw)
                } else {
                    showProblem(problem, raw, ssh)
                }
            }
        }
    }

    override fun onState(state: Int, message: String?) {
        this.state = state
        val t = target
        when (state) {
            NativeSession.STATE_CONNECTING -> showConnecting(Stage.REACH)
            NativeSession.STATE_AUTHENTICATING -> showConnecting(Stage.SIGN_IN)
            NativeSession.STATE_CONNECTED -> {
                // Only the first connect of a target: a reconnect keeps whatever the user chose with F8.
                val firstConnect = !everConnected
                everConnected = true
                if (firstConnect && !fullscreen.isFullscreen && AppSettingsStore.get(this).startFullscreen) {
                    fullscreen.enter()
                }
                reconnectAttempt = 0
                stopTicker()
                panel.hide()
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
                val problem = ConnectionProblems.classifyAuth(message)
                if (problem == Problem.BLOCKED) blockedUntil = SystemClock.elapsedRealtime() + BLOCKED_WAIT_MS
                showProblem(problem, message, null)
            }
            NativeSession.STATE_DISCONNECTED, NativeSession.STATE_ERROR -> {
                endSession()
                if (userDisconnect) return
                val problem = if (isOffline()) Problem.OFFLINE else ConnectionProblems.classify(message, everConnected)
                connectionLost(problem, message)
            }
        }
    }

    /** Lost or could not reach the server: back off and retry if the user wants that. */
    private fun connectionLost(problem: Problem, message: String?) {
        val settings = AppSettingsStore.get(this)
        val retryable = problem !in NOT_RETRIED
        if (settings.autoReconnect && everConnected && retryable && reconnectAttempt < MAX_RECONNECTS) {
            val delay = RECONNECT_BASE_MS shl reconnectAttempt
            reconnectAttempt++
            val at = SystemClock.elapsedRealtime() + delay
            main.postDelayed(reconnect, delay)
            startTicker { showReconnecting(problem, message, at) }
        } else {
            showProblem(problem, message, target?.ssh)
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

    // ------------------------------------------------------------------ status screen

    /** The stages of connecting, in order; the status screen ticks them off. */
    private enum class Stage { TUNNEL, REACH, SIGN_IN }

    private fun showConnecting(stage: Stage) {
        val t = target ?: return
        stopTicker()
        val stages = buildList {
            t.ssh?.let { add(Stage.TUNNEL to getString(R.string.status_step_tunnel, it.host)) }
            add(Stage.REACH to getString(if (t.ssh != null) R.string.status_step_reach_ssh else R.string.status_step_reach))
            add(Stage.SIGN_IN to getString(R.string.status_step_sign_in))
        }
        val steps = stages.map { (s, label) ->
            val stepState = when {
                s.ordinal < stage.ordinal -> StatusPanel.StepState.DONE
                s == stage -> StatusPanel.StepState.ACTIVE
                else -> StatusPanel.StepState.PENDING
            }
            StatusPanel.Step(label, stepState)
        }
        panel.show(
            Model(
                tone = Tone.BUSY,
                title = getString(R.string.status_connecting_title, t.name),
                subtitle = t.subtitle,
                steps = steps,
                quiet = closeAction(R.string.status_cancel),
            ),
        )
        Log.i(TAG, "connecting to ${t.name}: $stage")
    }

    private fun showProblem(problem: Problem, raw: String?, ssh: SshTunnel.Params?) {
        val t = target ?: return showNoTarget()
        Log.i(TAG, "problem $problem: $raw")
        if (problem == Problem.BLOCKED) {
            // One try is allowed again once the server's block has passed: count down to it.
            startTicker {
                val left = secondsUntil(blockedUntil)
                val again = if (left > 0) {
                    Action(getString(R.string.status_try_again_in, left), Key.ENTER, R.drawable.ic_timer, enabled = false) {}
                } else {
                    stopTicker()
                    tryAgainAction(Key.ENTER)
                }
                panel.show(problemModel(t, problem, raw, ssh).copy(primary = again, secondary = null))
            }
        } else {
            stopTicker()
            panel.show(problemModel(t, problem, raw, ssh))
        }
    }

    /** Lost while connected: the same explanation, plus a countdown to the next automatic try. */
    private fun showReconnecting(problem: Problem, raw: String?, at: Long) {
        val t = target ?: return
        val base = problemModel(t, problem, raw, t.ssh)
        val countdown = getString(R.string.status_retrying, secondsUntil(at).coerceAtLeast(1), reconnectAttempt, MAX_RECONNECTS)
        panel.show(
            base.copy(
                tone = Tone.WARNING,
                message = "${base.message}\n\n$countdown",
                primary = Action(getString(R.string.status_reconnect_now), Key.ENTER, R.drawable.ic_refresh) {
                    reconnectAttempt = 0
                    connect()
                },
                secondary = null,
            ),
        )
    }

    /** What went wrong, why, and the one next step (docs/design/README.md, Voice). */
    private fun problemModel(t: Target, problem: Problem, raw: String?, ssh: SshTunnel.Params?): Model {
        val name = t.name
        val technical = raw?.takeIf { it.isNotBlank() }?.let { getString(R.string.status_details, it) }.orEmpty()
        val close = closeAction()
        val base = Model(tone = Tone.ERROR, title = name, subtitle = t.subtitle, technical = technical, quiet = close)
        // The fix is in the computer's settings (Enter edits), or on the computer itself (Enter tries again).
        val fixFirst = { label: Int ->
            val password = label == R.string.status_add_password || label == R.string.status_change_password
            val edit = editAction(Key.ENTER, label, focusPassword = password)
            if (edit != null) base.copy(primary = edit, secondary = tryAgainAction(Key.R))
            else base.copy(primary = tryAgainAction(Key.ENTER))
        }
        val retryFirst = base.copy(primary = tryAgainAction(Key.ENTER), secondary = editAction(Key.E))
        val reconnectFirst = base.copy(
            tone = Tone.WARNING,
            primary = Action(getString(R.string.status_reconnect_now), Key.ENTER, R.drawable.ic_refresh) { retry() },
        )
        return when (problem) {
            Problem.WRONG_PASSWORD -> if (t.password == null && t.obfuscatedPassword == null) {
                fixFirst(R.string.status_add_password).copy(
                    tone = Tone.WARNING, badge = R.drawable.ic_key, technical = "",
                    title = getString(R.string.status_no_password_title, name),
                    message = getString(R.string.status_no_password_message),
                )
            } else {
                fixFirst(R.string.status_change_password).copy(
                    badge = R.drawable.ic_key,
                    title = getString(R.string.status_password_title),
                    message = getString(R.string.status_password_message, name),
                    // "Authentication failed" says nothing the title doesn't; other reasons may help.
                    technical = if (raw.orEmpty().startsWith("Authentication fail")) "" else technical,
                )
            }
            Problem.BLOCKED -> base.copy(
                tone = Tone.WARNING, badge = R.drawable.ic_timer,
                title = getString(R.string.status_blocked_title, name),
                message = getString(R.string.status_blocked_message),
            )
            Problem.UNSUPPORTED_AUTH -> base.copy(
                badge = R.drawable.ic_lock,
                title = getString(R.string.status_unsupported_title, name),
                message = getString(R.string.status_unsupported_message),
                primary = close, quiet = null,
            )
            Problem.NOT_FOUND -> fixFirst(R.string.status_edit).copy(
                badge = R.drawable.ic_wifi_off,
                title = getString(R.string.status_not_found_title, name),
                message = getString(R.string.status_not_found_message, ssh?.host ?: t.host),
            )
            Problem.REFUSED -> if (ssh != null) {
                retryFirst.copy(
                    badge = R.drawable.ic_tunnel,
                    title = getString(R.string.status_ssh_refused_title, ssh.host),
                    message = getString(R.string.status_ssh_refused_message, ssh.port),
                )
            } else {
                retryFirst.copy(
                    badge = R.drawable.ic_desktop,
                    title = getString(R.string.status_refused_title),
                    message = getString(R.string.status_refused_message, name, t.port),
                )
            }
            Problem.NO_ANSWER -> retryFirst.copy(
                badge = R.drawable.ic_wifi_off,
                title = getString(R.string.status_no_answer_title, ssh?.host ?: name),
                message = getString(R.string.status_no_answer_message),
            )
            Problem.NOT_VNC -> fixFirst(R.string.status_edit).copy(
                badge = R.drawable.ic_desktop,
                title = getString(R.string.status_not_vnc_title),
                message = getString(R.string.status_not_vnc_message, hostPort(t.host, t.port)),
            )
            Problem.HUNG_UP -> retryFirst.copy(
                tone = Tone.WARNING, badge = R.drawable.ic_desktop,
                title = getString(R.string.status_hung_up_title, name),
                message = getString(R.string.status_hung_up_message),
            )
            Problem.ENDED -> reconnectFirst.copy(
                badge = R.drawable.ic_desktop,
                title = getString(R.string.status_ended_title, name),
                message = getString(R.string.status_ended_message),
            )
            Problem.DROPPED -> reconnectFirst.copy(
                badge = R.drawable.ic_wifi_off,
                title = getString(R.string.status_lost_title, name),
                message = getString(R.string.status_lost_message),
            )
            Problem.OFFLINE -> base.copy(
                tone = Tone.WARNING, badge = R.drawable.ic_wifi_off,
                title = getString(R.string.status_offline_title),
                message = getString(R.string.status_offline_message),
                primary = tryAgainAction(Key.ENTER),
            )
            Problem.OTHER -> retryFirst.copy(
                badge = R.drawable.ic_error,
                title = if (ssh != null) getString(R.string.status_ssh_failed_title) else getString(R.string.status_failed_title, name),
                message = getString(R.string.status_failed_message),
            )
        }
    }

    private fun showNoTarget() {
        stopTicker()
        panel.setComputer("", 0)
        panel.show(
            Model(
                tone = Tone.INFO, badge = R.drawable.ic_info,
                title = getString(R.string.status_no_target_title),
                message = getString(R.string.status_no_target_message),
                primary = closeAction(),
            ),
        )
    }

    /** Back from the editor with "Save" (not "Save and connect"). */
    private fun showSaved() {
        val t = target ?: return
        stopTicker()
        panel.show(
            Model(
                tone = Tone.INFO, badge = R.drawable.ic_check_circle,
                title = getString(R.string.status_saved_title),
                subtitle = t.subtitle,
                message = getString(R.string.status_saved_message, t.name),
                primary = Action(getString(R.string.status_connect), Key.ENTER, R.drawable.ic_arrow_forward) { retry() },
                quiet = closeAction(),
            ),
        )
    }

    /**
     * Trust on first use: show the presented fingerprint and pin it only on an explicit
     * yes. The pin goes to the saved connection, so later connects check it silently.
     */
    private fun showTrust(t: Target, ssh: SshTunnel.Params, fingerprint: String) {
        stopTicker()
        val server = sshLabel(ssh)
        panel.show(
            Model(
                tone = Tone.INFO, badge = R.drawable.ic_shield,
                title = getString(R.string.status_trust_title),
                subtitle = "${ssh.user}@$server",
                message = getString(R.string.status_trust_message, server),
                details = listOf(
                    StatusPanel.Detail(getString(R.string.status_trust_fingerprint), fingerprint),
                    StatusPanel.Detail(getString(R.string.status_trust_command), getString(R.string.status_trust_command_value)),
                ),
                note = getString(R.string.status_trust_note),
                primary = Action(getString(R.string.status_trust), Key.ENTER, R.drawable.ic_shield) { trust(t, ssh, fingerprint) },
                quiet = Action(getString(R.string.status_cancel), Key.ESC) { showUntrusted() },
            ),
        )
    }

    private fun trust(t: Target, ssh: SshTunnel.Params, fingerprint: String) {
        if (t.connectionId != 0L) {
            val store = ConnectionStores.get(this)
            store.get(t.connectionId)?.let { store.save(it.copy(sshHostKey = fingerprint)) }
        }
        if (target === t) {
            target = t.copy(ssh = ssh.copy(pinnedHostKey = fingerprint))
            connect()
        }
    }

    private fun showUntrusted() {
        panel.show(
            Model(
                tone = Tone.INFO, badge = R.drawable.ic_shield,
                title = getString(R.string.status_untrusted_title),
                subtitle = target?.subtitle.orEmpty(),
                message = getString(R.string.status_untrusted_message),
                primary = Action(getString(R.string.status_check_again), Key.ENTER, R.drawable.ic_refresh) { connect() },
                quiet = closeAction(),
            ),
        )
    }

    private fun showHostKeyChanged(ssh: SshTunnel.Params, expected: String, actual: String) {
        stopTicker()
        panel.show(
            Model(
                tone = Tone.ERROR, badge = R.drawable.ic_shield,
                title = getString(R.string.status_changed_title),
                subtitle = "${ssh.user}@${sshLabel(ssh)}",
                message = getString(R.string.status_changed_message, ssh.host),
                details = listOf(
                    StatusPanel.Detail(getString(R.string.status_changed_before), expected),
                    StatusPanel.Detail(getString(R.string.status_changed_now), actual),
                ),
                note = getString(R.string.status_changed_note),
                // Closing is the safe answer, so it is the main one; there is no "connect anyway".
                primary = closeAction(),
                secondary = editAction(Key.E),
            ),
        )
    }

    private fun showKeyRejected(ssh: SshTunnel.Params) {
        stopTicker()
        val copy = Action(getString(R.string.status_copy_key), if (keyCopied) Key.C else Key.ENTER, R.drawable.ic_copy) {
            copyPhoneKey(ssh)
        }
        val again = tryAgainAction(if (keyCopied) Key.ENTER else Key.R)
        panel.show(
            Model(
                tone = Tone.WARNING, badge = R.drawable.ic_key,
                title = getString(R.string.status_key_title),
                subtitle = "${ssh.user}@${sshLabel(ssh)}",
                message = getString(R.string.status_key_message, ssh.host, ssh.user),
                note = if (keyCopied) getString(R.string.status_key_copied) else "",
                primary = if (keyCopied) again else copy,
                secondary = if (keyCopied) copy else again,
                quiet = closeAction(),
            ),
        )
    }

    /** The public half only, the line authorized_keys needs. Keystore I/O: off the main thread. */
    private fun copyPhoneKey(ssh: SshTunnel.Params) {
        sshExecutor.execute {
            val line = runCatching { SshKeys.info().publicKeyLine }.onFailure { Log.w(TAG, "phone key: $it") }.getOrNull()
            main.post {
                if (line == null || isDestroyed) return@post
                getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText(getString(R.string.settings_ssh_clip_label), line))
                keyCopied = true
                showKeyRejected(ssh)
            }
        }
    }

    private fun showForwardRefused(t: Target, ssh: SshTunnel.Params, e: Throwable) {
        stopTicker()
        val raw = e.cause?.message ?: e.message
        panel.show(
            Model(
                tone = Tone.ERROR, badge = R.drawable.ic_tunnel,
                title = getString(R.string.status_forward_title),
                subtitle = "${ssh.user}@${sshLabel(ssh)}",
                message = getString(R.string.status_forward_message, ssh.host, hostPort(t.host, t.port)),
                technical = raw?.let { getString(R.string.status_details, it) }.orEmpty(),
                primary = tryAgainAction(Key.ENTER),
                secondary = editAction(Key.E),
                quiet = closeAction(),
            ),
        )
    }

    private fun tryAgainAction(key: Key) = Action(getString(R.string.status_try_again), key, R.drawable.ic_refresh) { retry() }

    /** Null for a debug target, which has no saved computer to edit. */
    private fun editAction(key: Key, label: Int = R.string.status_edit, focusPassword: Boolean = false): Action? =
        target?.takeIf { it.connectionId != 0L }?.let {
            Action(getString(label), key, R.drawable.ic_edit) { editComputer(focusPassword) }
        }

    private fun closeAction(label: Int = R.string.status_close) = Action(getString(label), Key.ESC) { finish() }

    /** "192.168.1.20:5901", "[fd00::5]:5901": always with the port, for messages about that port. */
    private fun hostPort(host: String, port: Int) = (if (host.contains(':')) "[$host]" else host) + ":" + port

    /** "server.example.com", with ":2222" only when it isn't the usual port. */
    private fun sshLabel(ssh: SshTunnel.Params) = if (ssh.port == 22) ssh.host else "${ssh.host}:${ssh.port}"

    /** A manual try: picks up whatever the editor changed meanwhile (password, address, key pin). */
    private fun retry() {
        val t = target ?: return
        if (t.connectionId != 0L) {
            val fresh = resolveTarget(Intent().putExtra(EXTRA_CONNECTION_ID, t.connectionId)) ?: return showNoTarget()
            target = fresh
            panel.setComputer(fresh.name, fresh.connectionId)
        }
        reconnectAttempt = 0
        connect()
    }

    private fun editComputer(focusPassword: Boolean = false) {
        val id = target?.connectionId?.takeIf { it != 0L } ?: return
        // Opens inside this window's task and comes back here (onActivityResult).
        @Suppress("DEPRECATION")
        startActivityForResult(
            Intent(this, ConnectionEditActivity::class.java)
                .putExtra(ConnectionEditActivity.EXTRA_CONNECTION_ID, id)
                .putExtra(ConnectionEditActivity.EXTRA_FOCUS_PASSWORD, focusPassword),
            REQUEST_EDIT,
        )
    }

    @Deprecated("Activity result API needs ComponentActivity; the viewer is a plain Activity.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_EDIT || resultCode != RESULT_OK || state == NativeSession.STATE_CONNECTED) return
        if (data?.getBooleanExtra(ConnectionEditActivity.RESULT_CONNECT, false) == true) {
            retry()
        } else {
            val t = target ?: return
            target = resolveTarget(Intent().putExtra(EXTRA_CONNECTION_ID, t.connectionId)) ?: return showNoTarget()
            target?.let { panel.setComputer(it.name, it.connectionId) }
            showSaved()
        }
    }

    private fun isOffline(): Boolean = getSystemService(ConnectivityManager::class.java)?.activeNetwork == null

    private fun secondsUntil(elapsedRealtime: Long): Int =
        ((elapsedRealtime - SystemClock.elapsedRealtime() + 999) / 1000).toInt().coerceAtLeast(0)

    /** Runs [render] now and once a second until [stopTicker] or the next [startTicker]. */
    private fun startTicker(render: () -> Unit) {
        stopTicker()
        val tick = object : Runnable {
            override fun run() {
                if (ticker !== this) return
                render()
                if (ticker === this) main.postDelayed(this, 1000)
            }
        }
        ticker = tick
        tick.run()
    }

    private fun stopTicker() {
        ticker?.let(main::removeCallbacks)
        ticker = null
    }

    // ------------------------------------------------------------------ F8 menu

    private fun showMenu() {
        val t = target
        ViewerMenu.show(
            this,
            ViewerMenuState(
                fullscreen.isFullscreen, capture.active, capture.mode, statsVisible,
                title = t?.name.orEmpty(),
                subtitle = t?.subtitle?.takeIf { it.isNotEmpty() }?.let { getString(R.string.viewer_menu_connected_to, it) }
                    ?: getString(R.string.viewer_menu_connected),
            ),
            this,
        )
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

    /** From the F8 menu: asks first when Settings says so. */
    override fun disconnect() {
        if (!AppSettingsStore.get(this).confirmDisconnect) return disconnectNow()
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.status_disconnect_title, target?.name.orEmpty()))
            .setMessage(R.string.status_disconnect_message)
            .setPositiveButton(R.string.status_disconnect_confirm) { _, _ -> disconnectNow() }
            .setNegativeButton(R.string.common_cancel, null)
            .create()
        DialogLook.polish(dialog, destructive = true)
        dialog.show()
    }

    private fun disconnectNow() {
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

    companion object {
        private const val TAG = "DexVNC/Viewer"
        private const val RESIZE_DEBOUNCE_MS = 200L
        private const val RECONNECT_BASE_MS = 1000L
        private const val MAX_RECONNECTS = 5
        /** Xvnc blocks for 10 s after the fifth failure and doubles that each time: a minute covers the usual case. */
        private const val BLOCKED_WAIT_MS = 60_000L
        private const val REQUEST_EDIT = 1
        /** Lost connections that another automatic try won't fix. */
        private val NOT_RETRIED = setOf(Problem.NOT_VNC, Problem.UNSUPPORTED_AUTH, Problem.BLOCKED, Problem.WRONG_PASSWORD)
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
