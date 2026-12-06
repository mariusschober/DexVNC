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
import kotlin.math.roundToInt

/**
 * Creates or edits one connection. Extra [EXTRA_CONNECTION_ID] (0 or absent means new) selects the entry.
 *
 * The password field works in three states. Typing replaces the saved password. "Clear saved
 * password" removes it and disables the field. Leaving both alone keeps the saved password.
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
    private lateinit var swViewOnly: MaterialSwitch
    private lateinit var swAutoQuality: MaterialSwitch
    private lateinit var qualityRow: View
    private lateinit var tvQuality: TextView
    private lateinit var sliderQuality: Slider
    private lateinit var swRemoteResize: MaterialSwitch
    private lateinit var swCaptureKeyboard: MaterialSwitch

    /** The entry being edited; null when creating. Its password is kept if the user does not type one. */
    private var existing: Connection? = null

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
        updateQualityVisibility()
        updateQualityLabel()
        updatePasswordHelper()
        refreshServerFeedback(showEmpty = false)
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

    /**
     * Live feedback for the server field. An empty field shows the help text until the user types
     * or tries to save. A preview of the resulting "host:port" appears for valid input.
     */
    private fun refreshServerFeedback(showEmpty: Boolean) {
        val text = etServer.text?.toString().orEmpty()
        if (text.isBlank() && !showEmpty) {
            tilServer.error = null
            tilServer.helperText = getString(R.string.edit_server_help)
            return
        }
        when (val result = HostPort.parse(text)) {
            is HostPortResult.Ok -> {
                tilServer.error = null
                tilServer.helperText = getString(
                    R.string.edit_server_preview,
                    HostPort.format(result.host, result.port),
                )
            }
            is HostPortResult.Error -> {
                tilServer.helperText = null
                tilServer.error = getString(result.error.messageRes())
            }
        }
    }

    private fun save() {
        val text = etServer.text?.toString().orEmpty()
        val server = when (val result = HostPort.parse(text)) {
            is HostPortResult.Ok -> result
            is HostPortResult.Error -> {
                refreshServerFeedback(showEmpty = true)
                etServer.requestFocus()
                return
            }
        }
        val typed = etPassword.text?.toString().orEmpty()
        val base = existing
        val password = when {
            cbClearPassword.isChecked -> null
            typed.isNotEmpty() -> typed
            else -> base?.password
        }
        val name = etName.text?.toString()?.trim().orEmpty().ifEmpty { server.host }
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
        private const val NO_ID = 0L

        /** Intent that creates ([connectionId] 0) or edits a connection. */
        fun intent(context: Context, connectionId: Long = NO_ID): Intent =
            Intent(context, ConnectionEditActivity::class.java).putExtra(EXTRA_CONNECTION_ID, connectionId)
    }
}
