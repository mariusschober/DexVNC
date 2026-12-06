package io.github.mariusschober.dexvnc.ui.launcher

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import io.github.mariusschober.dexvnc.BuildConfig
import io.github.mariusschober.dexvnc.R
import io.github.mariusschober.dexvnc.data.AppSettings
import io.github.mariusschober.dexvnc.data.AppSettingsStore
import io.github.mariusschober.dexvnc.data.Connection
import io.github.mariusschober.dexvnc.data.ConnectionStores
import io.github.mariusschober.dexvnc.ssh.SshKeys
import io.github.mariusschober.dexvnc.ui.design.ConnectionLook
import io.github.mariusschober.dexvnc.ui.design.KeyHint
import io.github.mariusschober.dexvnc.ui.design.DialogLook
import io.github.mariusschober.dexvnc.ui.design.KeyHints
import java.util.concurrent.Executors

/**
 * App settings, as one scrolling page: what happens when you connect, speed and display,
 * this phone's SSH key, the keyboard shortcuts, and the version. Every change is saved
 * immediately. Esc closes the dropdown if it is open, otherwise the screen.
 *
 * Each switch row toggles its switch when the row is clicked or activated from the keyboard.
 * The SSH key is loaded on a background thread (the Keystore calls can block), and its buttons
 * stay disabled until the key is ready.
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var swFullscreen: MaterialSwitch
    private lateinit var swStats: MaterialSwitch
    private lateinit var swWifi: MaterialSwitch
    private lateinit var swReconnect: MaterialSwitch
    private lateinit var swConfirm: MaterialSwitch
    private lateinit var dropdownConnectOnLaunch: MaterialAutoCompleteTextView
    private lateinit var tvSshFingerprint: TextView
    private lateinit var tvSshStorage: TextView
    private lateinit var btnSshCopy: MaterialButton
    private lateinit var btnSshShare: MaterialButton
    private lateinit var btnSshNew: MaterialButton

    /** Dropdown entries in display order. Index 0 is "None" (null). */
    private var choices: List<Connection?> = emptyList()

    /** The loaded key; null while it is being created and after a failed load. */
    private var sshKey: SshKeys.Info? = null

    /** Keystore work runs here, one call at a time, never on the main thread. */
    private val keyWorker = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        findViewById<View>(R.id.settings_root).applySystemBarInsets()

        swFullscreen = findViewById(R.id.sw_fullscreen)
        swStats = findViewById(R.id.sw_stats)
        swWifi = findViewById(R.id.sw_wifi)
        swReconnect = findViewById(R.id.sw_reconnect)
        swConfirm = findViewById(R.id.sw_confirm)
        dropdownConnectOnLaunch = findViewById(R.id.dd_connect_on_launch)
        tvSshFingerprint = findViewById(R.id.tv_ssh_fingerprint)
        tvSshStorage = findViewById(R.id.tv_ssh_storage)
        btnSshCopy = findViewById(R.id.btn_ssh_copy)
        btnSshShare = findViewById(R.id.btn_ssh_share)
        btnSshNew = findViewById(R.id.btn_ssh_new)

        val settings = AppSettingsStore.get(this)
        swFullscreen.isChecked = settings.startFullscreen
        swStats.isChecked = settings.showStatsOnConnect
        swWifi.isChecked = settings.wifiLowLatency
        swReconnect.isChecked = settings.autoReconnect
        swConfirm.isChecked = settings.confirmDisconnect

        bindSwitch(R.id.row_fullscreen, swFullscreen) { current, value -> current.copy(startFullscreen = value) }
        bindSwitch(R.id.row_stats, swStats) { current, value -> current.copy(showStatsOnConnect = value) }
        bindSwitch(R.id.row_wifi, swWifi) { current, value -> current.copy(wifiLowLatency = value) }
        bindSwitch(R.id.row_reconnect, swReconnect) { current, value -> current.copy(autoReconnect = value) }
        bindSwitch(R.id.row_confirm, swConfirm) { current, value -> current.copy(confirmDisconnect = value) }

        setupConnectOnLaunch(settings.connectOnLaunchId)
        btnSshCopy.setOnClickListener { sshKey?.let { copyPublicKey(it) } }
        btnSshShare.setOnClickListener { sshKey?.let { sharePublicKey(it) } }
        btnSshNew.setOnClickListener { confirmNewKey() }
        findViewById<MaterialButton>(R.id.btn_back).setOnClickListener { finish() }

        findViewById<TextView>(R.id.tv_about_title).text =
            getString(R.string.settings_about_title, BuildConfig.VERSION_NAME)
        renderShortcuts()
        KeyHints.render(
            findViewById<LinearLayout>(R.id.settings_hints),
            listOf(KeyHint("Esc", getString(R.string.settings_hint_back))),
        )
        loadSshKey(regenerate = false)
    }

    override fun onDestroy() {
        // shutdown, not shutdownNow: an interrupted Keystore call could leave the key half-created.
        keyWorker.shutdown()
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_ESCAPE) {
            if (dropdownConnectOnLaunch.isPopupShowing) {
                dropdownConnectOnLaunch.dismissDropDown()
            } else {
                finish()
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /** Switch changes and clicks on the whole row (for the mouse) both update the setting. */
    private fun bindSwitch(rowId: Int, toggle: MaterialSwitch, change: (AppSettings, Boolean) -> AppSettings) {
        toggle.setOnCheckedChangeListener { _, checked ->
            update { change(it, checked) }
        }
        findViewById<View>(rowId).setOnClickListener { toggle.toggle() }
    }

    private fun setupConnectOnLaunch(selectedId: Long) {
        choices = listOf<Connection?>(null) + ConnectionStores.get(this).list()
        val labels = choices.map { connection ->
            if (connection == null) {
                getString(R.string.settings_launch_off)
            } else {
                getString(R.string.settings_launch_item, connection.name, ConnectionLook.address(this, connection))
            }
        }
        dropdownConnectOnLaunch.setSimpleItems(labels.toTypedArray())
        val selected = choices.indexOfFirst { it != null && it.id == selectedId }.coerceAtLeast(0)
        // Filtering is off: the list must keep showing every choice.
        dropdownConnectOnLaunch.setText(labels[selected], false)
        dropdownConnectOnLaunch.setOnItemClickListener { _, _, position, _ ->
            val chosen = choices.getOrNull(position)
            update { it.copy(connectOnLaunchId = chosen?.id ?: 0L) }
        }
        // Enter, Space or Down opens the list when it is closed. Open lists handle their own keys.
        dropdownConnectOnLaunch.setOnKeyListener { _, keyCode, event ->
            val opens = keyCode == KeyEvent.KEYCODE_ENTER ||
                keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER ||
                keyCode == KeyEvent.KEYCODE_SPACE ||
                keyCode == KeyEvent.KEYCODE_DPAD_DOWN
            if (opens && event.action == KeyEvent.ACTION_DOWN && !dropdownConnectOnLaunch.isPopupShowing) {
                dropdownConnectOnLaunch.showDropDown()
                true
            } else {
                false
            }
        }
    }

    /** Fills the two shortcut lists: the list screen on the left, a remote screen on the right. */
    private fun renderShortcuts() {
        renderShortcutList(findViewById(R.id.keys_list), LIST_SHORTCUTS)
        renderShortcutList(findViewById(R.id.keys_session), SESSION_SHORTCUTS)
    }

    private fun renderShortcutList(container: LinearLayout, lines: List<Pair<List<String>, Int>>) {
        lines.forEachIndexed { index, (keys, labelRes) ->
            val line = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            KeyHints.render(line, listOf(KeyHint(keys, getString(labelRes))))
            container.addView(
                line,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { if (index > 0) topMargin = dp(8) },
            )
        }
    }

    /** Loads the key, or replaces it when [regenerate] is set. The result lands on the main thread. */
    private fun loadSshKey(regenerate: Boolean) {
        sshKey = null
        tvSshFingerprint.setText(R.string.settings_ssh_creating)
        tvSshStorage.visibility = View.GONE
        setSshButtonsEnabled(false)
        keyWorker.execute {
            val outcome = runCatching { if (regenerate) SshKeys.regenerate() else SshKeys.info() }
            runOnUiThread { if (!isDestroyed) showSshKey(outcome) }
        }
    }

    private fun showSshKey(outcome: Result<SshKeys.Info>) {
        outcome.onSuccess { info ->
            sshKey = info
            tvSshFingerprint.text = info.fingerprint
            // "unknown": the Keystore did not say; better no chip than a wrong one.
            val storage = storageRes(info.storage)
            if (storage != null) tvSshStorage.setText(storage)
            tvSshStorage.visibility = if (storage != null) View.VISIBLE else View.GONE
            setSshButtonsEnabled(true)
        }.onFailure { error ->
            // The class name only: no stack traces in the UI.
            tvSshFingerprint.text = getString(R.string.settings_ssh_unavailable, error.javaClass.simpleName)
            tvSshStorage.visibility = View.GONE
            setSshButtonsEnabled(false)
            // A broken key entry is replaced by creating a new one: keep that way open.
            btnSshNew.isEnabled = true
        }
    }

    private fun storageRes(storage: String): Int? = when (storage) {
        "StrongBox" -> R.string.settings_ssh_storage_strongbox
        "TEE" -> R.string.settings_ssh_storage_tee
        "software" -> R.string.settings_ssh_storage_software
        else -> null
    }

    private fun setSshButtonsEnabled(enabled: Boolean) {
        btnSshCopy.isEnabled = enabled
        btnSshShare.isEnabled = enabled
        btnSshNew.isEnabled = enabled
    }

    private fun copyPublicKey(key: SshKeys.Info) {
        val clipboard = getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.settings_ssh_clip_label), key.publicKeyLine))
        Toast.makeText(this, R.string.settings_ssh_copied, Toast.LENGTH_SHORT).show()
    }

    private fun sharePublicKey(key: SshKeys.Info) {
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, key.publicKeyLine)
        startActivity(Intent.createChooser(send, getString(R.string.settings_ssh_share_title)))
    }

    private fun confirmNewKey() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings_ssh_new_title)
            .setMessage(R.string.settings_ssh_new_message)
            .setNegativeButton(R.string.common_cancel, null)
            .setPositiveButton(R.string.settings_ssh_new_confirm) { _, _ -> loadSshKey(regenerate = true) }
            .create()
            .also { DialogLook.polish(it, destructive = true) }
            .show()
    }

    private fun update(change: (AppSettings) -> AppSettings) {
        AppSettingsStore.set(this, change(AppSettingsStore.get(this)))
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics,
    ).toInt()

    private companion object {
        /** Shortcuts on the list screen: keys to press, and what they do. */
        val LIST_SHORTCUTS: List<Pair<List<String>, Int>> = listOf(
            listOf("Enter") to R.string.settings_key_connect,
            listOf("E") to R.string.settings_key_edit,
            listOf("Del") to R.string.settings_key_delete,
            listOf("Shift", "F10") to R.string.settings_key_more,
            listOf("Ctrl", "N") to R.string.settings_key_add,
            listOf("Ctrl", ",") to R.string.settings_key_settings,
            listOf("Ctrl", "Q") to R.string.settings_key_quit,
        )

        /** Shortcuts on a remote screen, all behind F8. */
        val SESSION_SHORTCUTS: List<Pair<List<String>, Int>> = listOf(
            listOf("F8") to R.string.settings_key_menu,
            listOf("F8", "F") to R.string.settings_key_fullscreen,
            listOf("F8", "K") to R.string.settings_key_capture,
            listOf("F8", "C") to R.string.settings_key_cad,
            listOf("F8", "D") to R.string.settings_key_disconnect,
        )
    }
}
