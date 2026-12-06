package io.github.mariusschober.dexvnc.ui.launcher

import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import io.github.mariusschober.dexvnc.R
import io.github.mariusschober.dexvnc.data.AppSettings
import io.github.mariusschober.dexvnc.data.AppSettingsStore
import io.github.mariusschober.dexvnc.data.Connection
import io.github.mariusschober.dexvnc.data.ConnectionStores
import io.github.mariusschober.dexvnc.data.HostPort

/**
 * App settings. Every change is saved immediately. Esc closes the dropdown if it is open,
 * otherwise the screen.
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var swFullscreen: MaterialSwitch
    private lateinit var swStats: MaterialSwitch
    private lateinit var swWifi: MaterialSwitch
    private lateinit var swReconnect: MaterialSwitch
    private lateinit var swConfirm: MaterialSwitch
    private lateinit var dropdownConnectOnLaunch: MaterialAutoCompleteTextView

    /** Dropdown entries in display order. Index 0 is "Off" (null). */
    private var choices: List<Connection?> = emptyList()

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
        findViewById<MaterialButton>(R.id.btn_done).setOnClickListener { finish() }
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
                getString(R.string.settings_connect_off)
            } else {
                getString(R.string.settings_connection_label, connection.name, HostPort.format(connection.host, connection.port))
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

    private fun update(change: (AppSettings) -> AppSettings) {
        AppSettingsStore.set(this, change(AppSettingsStore.get(this)))
    }
}
