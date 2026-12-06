package io.github.mariusschober.dexvnc.ui.launcher

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import io.github.mariusschober.dexvnc.R
import io.github.mariusschober.dexvnc.data.Connection
import io.github.mariusschober.dexvnc.data.ConnectionStores
import io.github.mariusschober.dexvnc.data.HostPort
import io.github.mariusschober.dexvnc.data.HostPortResult
import io.github.mariusschober.dexvnc.data.SshEndpoint
import io.github.mariusschober.dexvnc.data.SshServerError
import io.github.mariusschober.dexvnc.data.SshServerResult
import io.github.mariusschober.dexvnc.data.SshUserError
import io.github.mariusschober.dexvnc.ssh.SshKeys
import io.github.mariusschober.dexvnc.ui.design.KeyHint
import io.github.mariusschober.dexvnc.ui.design.KeyHints
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * Adds or edits one computer. Extra [EXTRA_CONNECTION_ID] (0 or absent means new) selects the entry.
 *
 * Four cards, in the order a newcomer thinks about it: the computer's name; how to reach it
 * (Direct, or Secure tunnel with the SSH server, user, this phone's key and the server's pinned
 * identity); the screen-sharing password; picture and control options.
 *
 * The password field works in three states. Typing replaces the saved password. "Remove the saved
 * password" removes it and disables the field. Leaving both alone keeps the saved password.
 * Through SSH the VNC address is the one seen from the SSH server; a different SSH server host
 * or port drops the pinned server key on save.
 *
 * Keys: Enter moves to the next field (Enter in the password field runs the main action),
 * Ctrl+S saves, Ctrl+Enter saves and connects, Esc cancels. The result carries
 * [RESULT_CONNECTION_ID] so the list can focus the entry, and [RESULT_CONNECT] for "and connect".
 */
class ConnectionEditActivity : AppCompatActivity() {

    private lateinit var tvTitle: TextView
    private lateinit var tilServer: TextInputLayout
    private lateinit var etName: TextInputEditText
    private lateinit var etServer: TextInputEditText
    private lateinit var tilPassword: TextInputLayout
    private lateinit var etPassword: TextInputEditText
    private lateinit var cbClearPassword: MaterialCheckBox
    private lateinit var tgRoute: MaterialButtonToggleGroup
    private lateinit var tvRouteHelp: TextView
    private lateinit var sshFields: View
    private lateinit var sshTrust: View
    private lateinit var tvPhoneKey: TextView
    private lateinit var btnCopyKey: MaterialButton
    private lateinit var tilSshServer: TextInputLayout
    private lateinit var etSshServer: TextInputEditText
    private lateinit var tilSshUser: TextInputLayout
    private lateinit var etSshUser: TextInputEditText
    private lateinit var tvSshHostKey: TextView
    private lateinit var btnForgetHostKey: MaterialButton
    private lateinit var swViewOnly: MaterialSwitch
    private lateinit var tgQuality: MaterialButtonToggleGroup
    private lateinit var qualityRow: View
    private lateinit var tvQuality: TextView
    private lateinit var sliderQuality: Slider
    private lateinit var swRemoteResize: MaterialSwitch
    private lateinit var swCaptureKeyboard: MaterialSwitch

    /** The entry being edited; null when creating. Its password is kept if the user does not type one. */
    private var existing: Connection? = null

    /** Pinned SSH host key as shown in the form. Forget clears it; saving keeps it unless the SSH server changed. */
    private var hostKeyPin: String = ""

    /** This phone's public key line, once loaded (for "Copy key"). */
    private var phoneKey: SshKeys.Info? = null
    private var phoneKeyRequested = false

    /** Keystore work runs here, never on the main thread. */
    private val keyWorker = Executors.newSingleThreadExecutor()

    private val sshOn: Boolean
        get() = tgRoute.checkedButtonId == R.id.btn_route_ssh

    private val autoQuality: Boolean
        get() = tgQuality.checkedButtonId == R.id.btn_quality_auto

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_connection_edit)
        findViewById<View>(R.id.editor_root).applySystemBarInsets()
        bindViews()

        val id = intent.getLongExtra(EXTRA_CONNECTION_ID, NO_ID)
        if (id != NO_ID) {
            val found = ConnectionStores.get(this).get(id)
            if (found == null) {
                Toast.makeText(this, R.string.edit_not_found, Toast.LENGTH_LONG).show()
                setResult(RESULT_CANCELED)
                finish()
                return
            }
            existing = found
        }
        populate(existing)
        wireListeners()
        // A new computer starts with the cursor in the first field, so typing just works.
        if (savedInstanceState == null) {
            when {
                // From the viewer's "Change password": straight to the field (the scroll view follows focus).
                intent.getBooleanExtra(EXTRA_FOCUS_PASSWORD, false) -> etPassword.requestFocus()
                existing == null -> etName.requestFocus()
            }
        }
        KeyHints.render(
            findViewById(R.id.editor_hints),
            listOf(
                KeyHint(listOf("Ctrl", "S"), getString(R.string.edit_hint_save)),
                KeyHint(listOf("Ctrl", "Enter"), getString(R.string.edit_hint_save_connect)),
                KeyHint("Esc", getString(R.string.edit_hint_cancel)),
            ),
        )
    }

    override fun onDestroy() {
        keyWorker.shutdown()
        super.onDestroy()
    }

    private fun bindViews() {
        tvTitle = findViewById(R.id.edit_title)
        tilServer = findViewById(R.id.til_server)
        etName = findViewById(R.id.et_name)
        etServer = findViewById(R.id.et_server)
        tilPassword = findViewById(R.id.til_password)
        etPassword = findViewById(R.id.et_password)
        cbClearPassword = findViewById(R.id.cb_clear_password)
        tgRoute = findViewById(R.id.tg_route)
        tvRouteHelp = findViewById(R.id.tv_route_help)
        sshFields = findViewById(R.id.ssh_fields)
        sshTrust = findViewById(R.id.ssh_trust)
        tvPhoneKey = findViewById(R.id.tv_phone_key)
        btnCopyKey = findViewById(R.id.btn_copy_key)
        tilSshServer = findViewById(R.id.til_ssh_server)
        etSshServer = findViewById(R.id.et_ssh_server)
        tilSshUser = findViewById(R.id.til_ssh_user)
        etSshUser = findViewById(R.id.et_ssh_user)
        tvSshHostKey = findViewById(R.id.tv_ssh_hostkey)
        btnForgetHostKey = findViewById(R.id.btn_forget_hostkey)
        swViewOnly = findViewById(R.id.sw_view_only)
        tgQuality = findViewById(R.id.tg_quality)
        qualityRow = findViewById(R.id.quality_row)
        tvQuality = findViewById(R.id.tv_quality)
        sliderQuality = findViewById(R.id.slider_quality)
        swRemoteResize = findViewById(R.id.sw_remote_resize)
        swCaptureKeyboard = findViewById(R.id.sw_capture_keyboard)
    }

    /** Sets the form from [connection] (or defaults). Runs before listeners are attached. */
    private fun populate(connection: Connection?) {
        tvTitle.text = if (connection == null) {
            getString(R.string.edit_title_new)
        } else {
            getString(R.string.edit_title_edit, connection.name)
        }
        val adding = connection == null
        findViewById<MaterialButton>(R.id.btn_save).setText(if (adding) R.string.edit_add else R.string.edit_save)
        findViewById<MaterialButton>(R.id.btn_save_connect)
            .setText(if (adding) R.string.edit_add_connect else R.string.edit_save_connect)
        val defaults = Connection(name = "", host = "")
        val source = connection ?: defaults
        if (connection != null) {
            etName.setText(connection.name)
            etServer.setText(HostPort.format(connection.host, connection.port))
            cbClearPassword.visibility = if (connection.password != null) View.VISIBLE else View.GONE
        }
        swViewOnly.isChecked = source.viewOnly
        tgQuality.check(if (source.autoSelect) R.id.btn_quality_auto else R.id.btn_quality_custom)
        sliderQuality.value = source.qualityLevel.coerceIn(0, 9).toFloat()
        swRemoteResize.isChecked = source.remoteResize
        swCaptureKeyboard.isChecked = source.captureKeyboard
        tgRoute.check(if (source.sshEnabled) R.id.btn_route_ssh else R.id.btn_route_direct)
        if (source.sshHost.isNotEmpty()) etSshServer.setText(SshEndpoint.formatServer(source.sshHost, source.sshPort))
        etSshUser.setText(source.sshUser)
        hostKeyPin = source.sshHostKey
        updateQualityVisibility()
        updateQualityLabel()
        updatePasswordHelper()
        updateSshUi()
    }

    private fun wireListeners() {
        etName.setOnKeyListener(advanceOnEnter)
        etServer.setOnKeyListener(advanceOnEnter)
        etServer.onTextChanged { refreshServerFeedback(showEmpty = false) }

        etPassword.setOnKeyListener { _, keyCode, event ->
            if (isEnterPress(keyCode, event)) {
                // The main action: a new computer is added and opened, an edit is saved.
                save(connect = existing == null)
                true
            } else {
                isEnterRelease(keyCode, event)
            }
        }
        etPassword.onTextChanged { typed ->
            // Typing a new password cancels a pending "clear".
            if (typed.isNotEmpty() && cbClearPassword.isChecked) cbClearPassword.isChecked = false
            updatePasswordHelper()
        }
        cbClearPassword.setOnCheckedChangeListener { _, checked ->
            etPassword.isEnabled = !checked
            if (checked) etPassword.setText("")
            updatePasswordHelper()
        }

        tgRoute.addOnButtonCheckedListener { _, id, checked -> if (checked) onRouteChanged(id == R.id.btn_route_ssh) }
        etSshServer.setOnKeyListener(advanceOnEnter)
        etSshServer.onTextChanged { refreshSshServerFeedback(showEmpty = false) }
        etSshUser.setOnKeyListener(advanceOnEnter)
        etSshUser.onTextChanged { refreshSshUserFeedback(showEmpty = false) }
        btnForgetHostKey.setOnClickListener { forgetHostKey() }
        btnCopyKey.setOnClickListener { copyPhoneKey() }

        tgQuality.addOnButtonCheckedListener { _, _, checked -> if (checked) updateQualityVisibility() }
        sliderQuality.addOnChangeListener { _, _, _ -> updateQualityLabel() }

        // The whole row toggles its switch, so keyboard focus and hover light up the row.
        bindRow(R.id.row_remote_resize, swRemoteResize)
        bindRow(R.id.row_capture_keyboard, swCaptureKeyboard)
        bindRow(R.id.row_view_only, swViewOnly)

        findViewById<MaterialButton>(R.id.btn_save).setOnClickListener { save(connect = false) }
        findViewById<MaterialButton>(R.id.btn_save_connect).setOnClickListener { save(connect = true) }
        findViewById<MaterialButton>(R.id.btn_cancel).setOnClickListener { cancel() }
        findViewById<MaterialButton>(R.id.btn_back).setOnClickListener { cancel() }
    }

    private fun bindRow(rowId: Int, toggle: MaterialSwitch) {
        findViewById<LinearLayout>(rowId).setOnClickListener { toggle.toggle() }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            if (event.isCtrlPressed && event.keyCode == KeyEvent.KEYCODE_S) {
                save(connect = false)
                return true
            }
            if (event.isCtrlPressed && (event.keyCode == KeyEvent.KEYCODE_ENTER || event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)) {
                save(connect = true)
                return true
            }
            if (event.keyCode == KeyEvent.KEYCODE_ESCAPE) {
                cancel()
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    /** Enter moves to the next text field, skipping the buttons in between (route, copy key). */
    private val advanceOnEnter = View.OnKeyListener { view, keyCode, event ->
        if (isEnterPress(keyCode, event)) {
            val next = when (view) {
                etName -> if (sshOn) etSshServer else etServer
                etSshServer -> etSshUser
                etSshUser -> etServer
                etServer -> etPassword
                else -> view.focusSearch(View.FOCUS_FORWARD)
            }
            next?.requestFocus()
            true
        } else {
            isEnterRelease(keyCode, event)
        }
    }

    private fun isEnter(keyCode: Int): Boolean =
        keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER

    private fun isEnterPress(keyCode: Int, event: KeyEvent): Boolean =
        isEnter(keyCode) && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0

    /**
     * The release of an Enter whose press already moved focus arrives at the field that just got
     * focus. Left to TextView, it runs that field's editor action and focus jumps a second field.
     */
    private fun isEnterRelease(keyCode: Int, event: KeyEvent): Boolean =
        isEnter(keyCode) && event.action == KeyEvent.ACTION_UP

    private fun updateQualityVisibility() {
        qualityRow.visibility = if (autoQuality) View.GONE else View.VISIBLE
    }

    private fun updateQualityLabel() {
        tvQuality.text = getString(R.string.edit_quality_value, sliderQuality.value.roundToInt())
    }

    private fun updatePasswordHelper() {
        val saved = existing?.password != null
        tilPassword.helperText = when {
            saved && etPassword.text?.isNotEmpty() == true -> getString(R.string.edit_password_will_replace)
            cbClearPassword.isChecked -> getString(R.string.edit_password_will_clear)
            saved -> getString(R.string.edit_password_unchanged)
            else -> getString(R.string.edit_password_none)
        }
    }

    /** Secure tunnel chosen: an empty VNC address gets the usual one for a server behind SSH. */
    private fun onRouteChanged(ssh: Boolean) {
        if (ssh && etServer.text.isNullOrBlank()) etServer.setText(R.string.edit_server_ssh_default)
        updateSshUi()
    }

    /**
     * Applies the route to the form: shows or hides the SSH fields and the key and identity panel,
     * changes the VNC address label, and refreshes the feedback under each field.
     */
    private fun updateSshUi() {
        val on = sshOn
        sshFields.visibility = if (on) View.VISIBLE else View.GONE
        sshTrust.visibility = if (on) View.VISIBLE else View.GONE
        tvRouteHelp.setText(if (on) R.string.edit_route_ssh_help else R.string.edit_route_direct_help)
        tilServer.hint = getString(if (on) R.string.edit_server_label_ssh else R.string.edit_server_label)
        tilServer.placeholderText = if (on) getString(R.string.edit_server_ssh_default) else getString(R.string.edit_server_placeholder)
        tilServer.setStartIconDrawable(if (on) R.drawable.ic_tunnel else R.drawable.ic_desktop)
        if (on) loadPhoneKey()
        if (on) {
            refreshSshServerFeedback(showEmpty = false)
            refreshSshUserFeedback(showEmpty = false)
        } else {
            tilSshServer.error = null
            tilSshUser.error = null
        }
        refreshServerFeedback(showEmpty = false)
        updateHostKeyUi()
    }

    private fun updateHostKeyUi() {
        val pinned = hostKeyPin.isNotEmpty()
        tvSshHostKey.text = if (pinned) {
            getString(R.string.edit_identity_pinned, hostKeyPin)
        } else {
            getString(R.string.edit_identity_none)
        }
        btnForgetHostKey.visibility = if (pinned) View.VISIBLE else View.GONE
    }

    /** Clears the pinned key in the form. It is removed from the store when the connection is saved. */
    private fun forgetHostKey() {
        // The button hides itself, so keep keyboard focus on the next control instead of losing it.
        val hadFocus = btnForgetHostKey.hasFocus()
        val next = btnForgetHostKey.focusSearch(View.FOCUS_FORWARD)
        hostKeyPin = ""
        updateHostKeyUi()
        if (hadFocus) next?.requestFocus()
    }

    /** Shows this phone's public key fingerprint once SSH is chosen. Keystore calls run on [keyWorker]. */
    private fun loadPhoneKey() {
        if (phoneKeyRequested) return
        phoneKeyRequested = true
        keyWorker.execute {
            val outcome = runCatching { SshKeys.info() }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                phoneKey = outcome.getOrNull()
                tvPhoneKey.text = phoneKey?.fingerprint ?: getString(R.string.edit_key_unavailable)
                btnCopyKey.isEnabled = phoneKey != null
            }
        }
    }

    private fun copyPhoneKey() {
        val key = phoneKey ?: return
        val clipboard = getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.settings_ssh_clip_label), key.publicKeyLine))
        Toast.makeText(this, R.string.edit_key_copied, Toast.LENGTH_LONG).show()
    }

    /**
     * Live feedback for the server field. An empty field shows the help text until the user types
     * or tries to save. A preview of the resulting "host:port" appears for valid input.
     */
    private fun refreshServerFeedback(showEmpty: Boolean) {
        val text = etServer.text?.toString().orEmpty()
        val sshOn = sshOn
        if (text.isBlank() && !showEmpty) {
            tilServer.error = null
            tilServer.helperText = getString(if (sshOn) R.string.edit_server_help_ssh else R.string.edit_server_help)
            return
        }
        when (val result = HostPort.parse(text)) {
            is HostPortResult.Ok -> {
                tilServer.error = null
                tilServer.helperText = getString(
                    if (sshOn) R.string.edit_server_preview_ssh else R.string.edit_server_preview,
                    if (result.host.contains(':')) "[${result.host}]" else result.host,
                    result.port,
                )
            }
            is HostPortResult.Error -> {
                tilServer.helperText = null
                tilServer.error = getString(result.error.messageRes())
            }
        }
    }

    private fun refreshSshServerFeedback(showEmpty: Boolean) {
        val text = etSshServer.text?.toString().orEmpty()
        if (text.isBlank() && !showEmpty) {
            tilSshServer.error = null
            tilSshServer.helperText = getString(R.string.edit_ssh_server_help)
            return
        }
        when (val result = SshEndpoint.parseServer(text)) {
            is SshServerResult.Ok -> {
                tilSshServer.error = null
                tilSshServer.helperText = getString(R.string.edit_ssh_server_help)
            }
            is SshServerResult.Error -> {
                tilSshServer.helperText = null
                tilSshServer.error = getString(result.error.messageRes())
            }
        }
    }

    private fun refreshSshUserFeedback(showEmpty: Boolean) {
        val text = etSshUser.text?.toString()?.trim().orEmpty()
        if (text.isEmpty() && !showEmpty) {
            tilSshUser.error = null
            tilSshUser.helperText = getString(R.string.edit_ssh_user_help)
            return
        }
        val error = SshEndpoint.checkUser(text)
        tilSshUser.error = error?.let { getString(it.messageRes()) }
        tilSshUser.helperText = if (error == null) getString(R.string.edit_ssh_user_help) else null
    }

    private fun save(connect: Boolean) {
        val sshOn = sshOn
        val vnc = HostPort.parse(etServer.text?.toString().orEmpty())
        val sshServer = if (sshOn) SshEndpoint.parseServer(etSshServer.text?.toString().orEmpty()) else null
        val sshUser = etSshUser.text?.toString()?.trim().orEmpty()
        val sshUserError = if (sshOn) SshEndpoint.checkUser(sshUser) else null

        // Every field shows its error. Focus goes to the first invalid field in form order.
        refreshServerFeedback(showEmpty = true)
        if (sshOn) {
            refreshSshServerFeedback(showEmpty = true)
            refreshSshUserFeedback(showEmpty = true)
        }
        val server = vnc as? HostPortResult.Ok
        val tunnel = sshServer as? SshServerResult.Ok
        val firstInvalid = when {
            server == null -> etServer
            sshOn && tunnel == null -> etSshServer
            sshOn && sshUserError != null -> etSshUser
            else -> null
        }
        if (firstInvalid != null || server == null) {
            firstInvalid?.requestFocus()
            return
        }

        val base = existing
        val typed = etPassword.text?.toString().orEmpty()
        val password = when {
            cbClearPassword.isChecked -> null
            typed.isNotEmpty() -> typed
            else -> base?.password
        }
        val name = etName.text?.toString()?.trim().orEmpty().ifEmpty { server.host }
        // Another SSH server must be confirmed again, so a changed host or port drops the pinned key.
        val tunnelMoved = tunnel != null && (tunnel.host != base?.sshHost || tunnel.port != base?.sshPort)
        val connection = Connection(
            id = base?.id ?: NO_ID,
            name = name,
            host = server.host,
            port = server.port,
            password = password,
            viewOnly = swViewOnly.isChecked,
            autoSelect = autoQuality,
            qualityLevel = sliderQuality.value.roundToInt().coerceIn(0, 9),
            remoteResize = swRemoteResize.isChecked,
            captureKeyboard = swCaptureKeyboard.isChecked,
            lastUsed = base?.lastUsed ?: 0L,
            sshEnabled = sshOn,
            // With SSH off, the stored SSH server and user stay as they were, so switching SSH back on restores them.
            sshHost = tunnel?.host ?: base?.sshHost.orEmpty(),
            sshPort = tunnel?.port ?: base?.sshPort ?: SshEndpoint.DEFAULT_PORT,
            sshUser = if (sshOn) sshUser else base?.sshUser.orEmpty(),
            sshHostKey = if (tunnelMoved) "" else hostKeyPin,
        )
        val savedId = try {
            ConnectionStores.get(this).save(connection)
        } catch (e: IllegalStateException) {
            Toast.makeText(this, R.string.edit_save_failed, Toast.LENGTH_LONG).show()
            return
        }
        setResult(RESULT_OK, Intent().putExtra(RESULT_CONNECTION_ID, savedId).putExtra(RESULT_CONNECT, connect))
        finish()
    }

    private fun cancel() {
        setResult(RESULT_CANCELED)
        finish()
    }

    companion object {
        const val EXTRA_CONNECTION_ID = "connection_id"
        /** Boolean: open with the cursor in the password field. */
        const val EXTRA_FOCUS_PASSWORD = "focus_password"
        const val RESULT_CONNECTION_ID = "connection_id"
        /** Boolean: the user chose "Save and connect"; the list connects right away. */
        const val RESULT_CONNECT = "connect"
        private const val NO_ID = 0L

        /** Intent that creates ([connectionId] 0) or edits a connection. */
        fun intent(context: Context, connectionId: Long = NO_ID): Intent =
            Intent(context, ConnectionEditActivity::class.java).putExtra(EXTRA_CONNECTION_ID, connectionId)
    }
}

private fun SshServerError.messageRes(): Int = when (this) {
    SshServerError.EMPTY_HOST -> R.string.edit_ssh_server_empty
    SshServerError.HAS_SPACES -> R.string.hostport_error_spaces
    SshServerError.INVALID_HOST -> R.string.hostport_error_host
    SshServerError.INVALID_IPV6 -> R.string.hostport_error_ipv6
    SshServerError.UNCLOSED_BRACKET -> R.string.hostport_error_bracket
    SshServerError.BAD_BRACKET_SUFFIX -> R.string.edit_ssh_server_suffix
    SshServerError.MISSING_PORT -> R.string.hostport_error_missing_port
    SshServerError.INVALID_PORT -> R.string.edit_ssh_server_port
}

private fun SshUserError.messageRes(): Int = when (this) {
    SshUserError.EMPTY -> R.string.edit_ssh_user_empty
    SshUserError.INVALID -> R.string.edit_ssh_user_invalid
}
