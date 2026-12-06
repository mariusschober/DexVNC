package io.github.mariusschober.dexvnc.ui.launcher

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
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
import kotlin.math.roundToInt

/**
 * Creates or edits one connection. Extra [EXTRA_CONNECTION_ID] (0 or absent means new) selects the entry.
 *
 * The password field works in three states. Typing replaces the saved password. "Clear saved
 * password" removes it and disables the field. Leaving both alone keeps the saved password.
 *
 * "Connect through SSH" shows the SSH server and user, and the pinned server key with a Forget
 * button. With SSH on, the VNC address is the one seen from the SSH server. A different SSH
 * server host or port drops the pinned key on save.
 *
 * Keys: Enter moves to the next field (Enter in the password field saves), Ctrl+S saves, Esc cancels.
 * On save the result carries [RESULT_CONNECTION_ID] so the list can focus the entry.
 */
class ConnectionEditActivity : AppCompatActivity() {

    private lateinit var tvTitle: TextView
    private lateinit var tilServer: TextInputLayout
    private lateinit var etName: TextInputEditText
    private lateinit var etServer: TextInputEditText
    private lateinit var tilPassword: TextInputLayout
    private lateinit var etPassword: TextInputEditText
    private lateinit var cbClearPassword: MaterialCheckBox
    private lateinit var swSsh: MaterialSwitch
    private lateinit var sshFields: View
    private lateinit var tilSshServer: TextInputLayout
    private lateinit var etSshServer: TextInputEditText
    private lateinit var tilSshUser: TextInputLayout
    private lateinit var etSshUser: TextInputEditText
    private lateinit var tvSshHostKey: TextView
    private lateinit var btnForgetHostKey: MaterialButton
    private lateinit var swViewOnly: MaterialSwitch
    private lateinit var swAutoQuality: MaterialSwitch
    private lateinit var qualityRow: View
    private lateinit var tvQuality: TextView
    private lateinit var sliderQuality: Slider
    private lateinit var swRemoteResize: MaterialSwitch
    private lateinit var swCaptureKeyboard: MaterialSwitch

    /** The entry being edited; null when creating. Its password is kept if the user does not type one. */
    private var existing: Connection? = null

    /** Pinned SSH host key as shown in the form. Forget clears it; saving keeps it unless the SSH server changed. */
    private var hostKeyPin: String = ""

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
    }

    private fun bindViews() {
        tvTitle = findViewById(R.id.edit_title)
        tilServer = findViewById(R.id.til_server)
        etName = findViewById(R.id.et_name)
        etServer = findViewById(R.id.et_server)
        tilPassword = findViewById(R.id.til_password)
        etPassword = findViewById(R.id.et_password)
        cbClearPassword = findViewById(R.id.cb_clear_password)
        swSsh = findViewById(R.id.sw_ssh)
        sshFields = findViewById(R.id.ssh_fields)
        tilSshServer = findViewById(R.id.til_ssh_server)
        etSshServer = findViewById(R.id.et_ssh_server)
        tilSshUser = findViewById(R.id.til_ssh_user)
        etSshUser = findViewById(R.id.et_ssh_user)
        tvSshHostKey = findViewById(R.id.tv_ssh_hostkey)
        btnForgetHostKey = findViewById(R.id.btn_forget_hostkey)
        swViewOnly = findViewById(R.id.sw_view_only)
        swAutoQuality = findViewById(R.id.sw_auto_quality)
        qualityRow = findViewById(R.id.quality_row)
        tvQuality = findViewById(R.id.tv_quality)
        sliderQuality = findViewById(R.id.slider_quality)
        swRemoteResize = findViewById(R.id.sw_remote_resize)
        swCaptureKeyboard = findViewById(R.id.sw_capture_keyboard)
    }

    /** Sets the form from [connection] (or defaults). Runs before listeners are attached. */
    private fun populate(connection: Connection?) {
        tvTitle.setText(if (connection == null) R.string.edit_title_new else R.string.edit_title_edit)
        val defaults = Connection(name = "", host = "")
        val source = connection ?: defaults
        if (connection != null) {
            etName.setText(connection.name)
            etServer.setText(HostPort.format(connection.host, connection.port))
            cbClearPassword.visibility = if (connection.password != null) View.VISIBLE else View.GONE
        }
        swViewOnly.isChecked = source.viewOnly
        swAutoQuality.isChecked = source.autoSelect
        sliderQuality.value = source.qualityLevel.coerceIn(0, 9).toFloat()
        swRemoteResize.isChecked = source.remoteResize
        swCaptureKeyboard.isChecked = source.captureKeyboard
        swSsh.isChecked = source.sshEnabled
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
                save()
                true
            } else {
                false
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

        swSsh.setOnCheckedChangeListener { _, checked -> onSshToggled(checked) }
        etSshServer.setOnKeyListener(advanceOnEnter)
        etSshServer.onTextChanged { refreshSshServerFeedback(showEmpty = false) }
        etSshUser.setOnKeyListener(advanceOnEnter)
        etSshUser.onTextChanged { refreshSshUserFeedback(showEmpty = false) }
        btnForgetHostKey.setOnClickListener { forgetHostKey() }

        swAutoQuality.setOnCheckedChangeListener { _, _ -> updateQualityVisibility() }
        sliderQuality.addOnChangeListener { _, _, _ -> updateQualityLabel() }

        findViewById<MaterialButton>(R.id.btn_save).setOnClickListener { save() }
        findViewById<MaterialButton>(R.id.btn_cancel).setOnClickListener { cancel() }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            if (event.isCtrlPressed && event.keyCode == KeyEvent.KEYCODE_S) {
                save()
                return true
            }
            if (event.keyCode == KeyEvent.KEYCODE_ESCAPE) {
                cancel()
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private val advanceOnEnter = View.OnKeyListener { view, keyCode, event ->
        if (isEnterPress(keyCode, event)) {
            view.focusSearch(View.FOCUS_FORWARD)?.requestFocus()
            true
        } else {
            false
        }
    }

    private fun isEnterPress(keyCode: Int, event: KeyEvent): Boolean =
        (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) &&
            event.action == KeyEvent.ACTION_DOWN &&
            event.repeatCount == 0

    private fun updateQualityVisibility() {
        qualityRow.visibility = if (swAutoQuality.isChecked) View.GONE else View.VISIBLE
    }

    private fun updateQualityLabel() {
        tvQuality.text = getString(R.string.edit_quality_value, sliderQuality.value.roundToInt())
    }

    private fun updatePasswordHelper() {
        val saved = existing?.password != null
        tilPassword.helperText = when {
            etPassword.text?.isNotEmpty() == true -> getString(R.string.edit_password_will_replace)
            cbClearPassword.isChecked -> getString(R.string.edit_password_will_clear)
            saved -> getString(R.string.edit_password_unchanged)
            else -> getString(R.string.edit_password_none)
        }
    }

    /** The switch turned on: an empty VNC address gets the usual one for a server behind SSH. */
    private fun onSshToggled(on: Boolean) {
        if (on && etServer.text.isNullOrBlank()) etServer.setText(R.string.edit_server_ssh_default)
        updateSshUi()
    }

    /**
     * Applies the SSH switch to the form: shows or hides the SSH fields, changes the VNC address
     * label, and refreshes the feedback under each field.
     */
    private fun updateSshUi() {
        val on = swSsh.isChecked
        sshFields.visibility = if (on) View.VISIBLE else View.GONE
        tilServer.hint = getString(if (on) R.string.edit_server_label_ssh else R.string.edit_server_label)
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
            getString(R.string.edit_ssh_hostkey_pinned, hostKeyPin)
        } else {
            getString(R.string.edit_ssh_hostkey_none)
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

    /**
     * Live feedback for the server field. An empty field shows the help text until the user types
     * or tries to save. A preview of the resulting "host:port" appears for valid input.
     */
    private fun refreshServerFeedback(showEmpty: Boolean) {
        val text = etServer.text?.toString().orEmpty()
        val sshOn = swSsh.isChecked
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
                    HostPort.format(result.host, result.port),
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

    private fun save() {
        val sshOn = swSsh.isChecked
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
            autoSelect = swAutoQuality.isChecked,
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
        setResult(RESULT_OK, Intent().putExtra(RESULT_CONNECTION_ID, savedId))
        finish()
    }

    private fun cancel() {
        setResult(RESULT_CANCELED)
        finish()
    }

    companion object {
        const val EXTRA_CONNECTION_ID = "connection_id"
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
