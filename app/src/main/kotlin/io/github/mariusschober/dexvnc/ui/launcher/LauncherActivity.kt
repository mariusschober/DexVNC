package io.github.mariusschober.dexvnc.ui.launcher

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.Menu
import android.view.View
import android.widget.PopupMenu
import android.widget.Toast
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.doOnNextLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.mariusschober.dexvnc.R
import io.github.mariusschober.dexvnc.data.AppSettingsStore
import io.github.mariusschober.dexvnc.data.Connection
import io.github.mariusschober.dexvnc.data.ConnectionStore
import io.github.mariusschober.dexvnc.data.ConnectionStores
import io.github.mariusschober.dexvnc.shortcut.ConnectionShortcuts
import io.github.mariusschober.dexvnc.viewer.ViewerActivity

/**
 * Connection list, the app's entry point.
 *
 * Keyboard: Up/Down move between rows, Enter connects, E or F2 edits, Delete removes (after
 * confirmation), Menu or Shift+F10 opens the row menu, Ctrl+N adds, Ctrl+, opens settings,
 * Ctrl+Q or Esc leaves. Mouse: click connects, right-click opens the row menu.
 *
 * Keys are handled in [dispatchKeyEvent] before the views see them, and the matching key-up is
 * swallowed. That keeps a row from also reacting to the Enter that the list already handled.
 */
class LauncherActivity : AppCompatActivity() {

    private lateinit var store: ConnectionStore
    private lateinit var listView: RecyclerView
    private lateinit var emptyView: TextView
    private lateinit var adapter: ConnectionListAdapter

    /** Row to focus after the next list refresh (set by the editor, duplicate and delete). */
    private var pendingFocusId = NO_ID
    private var focusFirstRow = true
    private var lastFocusedId = NO_ID

    /** Key codes whose key-down this activity consumed; their key-up is swallowed as well. */
    private val swallowedKeyUps = HashSet<Int>()

    private val editorResult = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val id = result.data?.getLongExtra(ConnectionEditActivity.RESULT_CONNECTION_ID, NO_ID) ?: NO_ID
        if (result.resultCode == RESULT_OK && id != NO_ID) pendingFocusId = id
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_launcher)
        findViewById<View>(R.id.launcher_root).applySystemBarInsets()
        store = ConnectionStores.get(this)
        emptyView = findViewById(R.id.launcher_empty)
        listView = findViewById(R.id.connection_list)
        listView.layoutManager = LinearLayoutManager(this)
        adapter = ConnectionListAdapter(
            onActivate = { connect(it.id) },
            onMenu = { anchor, connection -> showMenu(anchor, connection) },
            onFocused = { lastFocusedId = it },
        )
        listView.adapter = adapter
        findViewById<MaterialButton>(R.id.btn_new).setOnClickListener { openEditor(NO_ID) }
        findViewById<MaterialButton>(R.id.btn_settings).setOnClickListener { openSettings() }
        // Only on a fresh start: a restored activity must not connect again.
        if (savedInstanceState == null) connectOnLaunchIfConfigured()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val connections = store.list()
        emptyView.visibility = if (connections.isEmpty()) View.VISIBLE else View.GONE
        adapter.submitList(connections) { restoreFocus() }
        ConnectionShortcuts.sync(this, connections)
    }

    private fun restoreFocus() {
        val items = adapter.currentList
        if (items.isEmpty()) {
            pendingFocusId = NO_ID
            focusFirstRow = false
            return
        }
        when {
            focusFirstRow -> {
                focusFirstRow = false
                focusRow(0)
            }
            pendingFocusId != NO_ID -> {
                val target = items.indexOfFirst { it.id == pendingFocusId }.coerceAtLeast(0)
                pendingFocusId = NO_ID
                focusRow(target)
            }
            // Focus was lost (its row was removed): put it back on the last row used.
            currentFocus == null -> focusRow(items.indexOfFirst { it.id == lastFocusedId }.coerceAtLeast(0))
        }
    }

    private fun focusRow(position: Int) {
        if (position < 0 || position >= adapter.itemCount) return
        // Focus once the RecyclerView has laid out the target row (scrollToPosition may need a pass).
        listView.doOnNextLayout {
            listView.findViewHolderForAdapterPosition(position)?.itemView?.requestFocus()
        }
        listView.scrollToPosition(position)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (handleKeyDown(event)) {
                swallowedKeyUps.add(event.keyCode)
                return true
            }
            KeyEvent.ACTION_UP -> if (swallowedKeyUps.remove(event.keyCode)) return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun handleKeyDown(event: KeyEvent): Boolean {
        val repeat = event.repeatCount > 0
        val ctrl = event.isCtrlPressed
        return when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_DOWN -> moveFocus(1)
            KeyEvent.KEYCODE_DPAD_UP -> moveFocus(-1)
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_DPAD_CENTER ->
                withFocusedRow(repeat) { connection, _ -> connect(connection.id) }
            KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_F2 ->
                !ctrl && withFocusedRow(repeat) { connection, _ -> openEditor(connection.id) }
            KeyEvent.KEYCODE_FORWARD_DEL ->
                withFocusedRow(repeat) { connection, _ -> confirmDelete(connection) }
            KeyEvent.KEYCODE_MENU ->
                withFocusedRow(repeat) { connection, row -> showMenu(row, connection) }
            KeyEvent.KEYCODE_F10 ->
                event.isShiftPressed && withFocusedRow(repeat) { connection, row -> showMenu(row, connection) }
            KeyEvent.KEYCODE_N -> ctrl && !repeat && run { openEditor(NO_ID); true }
            KeyEvent.KEYCODE_COMMA -> ctrl && !repeat && run { openSettings(); true }
            KeyEvent.KEYCODE_Q -> ctrl && !repeat && run { finish(); true }
            KeyEvent.KEYCODE_ESCAPE -> !repeat && run { finish(); true }
            else -> false
        }
    }

    /** Runs [action] for the focused row. Returns false when focus is not on a row. */
    private inline fun withFocusedRow(repeat: Boolean, action: (Connection, View) -> Unit): Boolean {
        val row = currentFocus ?: return false
        val connection = connectionFor(row) ?: return false
        if (!repeat) action(connection, row)
        return true
    }

    private fun connectionFor(row: View): Connection? {
        val holder = listView.findContainingViewHolder(row) ?: return null
        return adapter.currentList.getOrNull(holder.bindingAdapterPosition)
    }

    private fun moveFocus(delta: Int): Boolean {
        val count = adapter.itemCount
        if (count == 0) return false
        val current = currentRowPosition()
        return when {
            // Focus is on a header button: Down enters the list, Up is left to the default focus search.
            current < 0 -> if (delta > 0) {
                focusRow(0)
                true
            } else {
                false
            }
            else -> {
                focusRow((current + delta).coerceIn(0, count - 1))
                true
            }
        }
    }

    private fun currentRowPosition(): Int {
        val row = currentFocus ?: return -1
        return listView.findContainingViewHolder(row)?.bindingAdapterPosition ?: -1
    }

    private fun connect(id: Long) {
        if (store.get(id) == null) {
            refresh()
            return
        }
        store.markUsed(id)
        ViewerActivity.start(this, id)
    }

    private fun connectOnLaunchIfConfigured() {
        val id = AppSettingsStore.get(this).connectOnLaunchId
        if (id != NO_ID && store.get(id) != null) connect(id)
    }

    private fun openEditor(connectionId: Long) {
        editorResult.launch(ConnectionEditActivity.intent(this, connectionId))
    }

    private fun openSettings() {
        startActivity(Intent(this, SettingsActivity::class.java))
    }

    private fun duplicate(connection: Connection) {
        val copyName = getString(R.string.launcher_copy_name, connection.name)
        pendingFocusId = store.save(connection.copy(id = NO_ID, name = copyName, lastUsed = 0L))
        refresh()
    }

    private fun confirmDelete(connection: Connection) {
        val items = adapter.currentList
        val index = items.indexOfFirst { it.id == connection.id }
        val neighbour = items.getOrNull(index + 1) ?: items.getOrNull(index - 1)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.launcher_delete_title, connection.name))
            .setMessage(R.string.launcher_delete_message)
            .setNegativeButton(R.string.common_cancel, null)
            .setPositiveButton(R.string.launcher_delete_confirm) { _, _ ->
                store.delete(connection.id)
                pendingFocusId = neighbour?.id ?: NO_ID
                refresh()
            }
            .create()
        // Enter confirms and Esc cancels. Dialog keys are handled here, not by the list.
        dialog.setOnKeyListener { _, keyCode, event ->
            val press = event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0
            when (keyCode) {
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if (press) {
                        swallowedKeyUps.add(keyCode)
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
                    }
                    true
                }
                KeyEvent.KEYCODE_ESCAPE -> {
                    if (press) dialog.cancel()
                    true
                }
                else -> false
            }
        }
        dialog.show()
    }

    private fun showMenu(anchor: View, connection: Connection) {
        anchor.requestFocus()
        val popup = PopupMenu(this, anchor)
        popup.menu.add(Menu.NONE, MENU_CONNECT, 0, R.string.launcher_menu_connect)
        popup.menu.add(Menu.NONE, MENU_EDIT, 1, R.string.launcher_menu_edit)
        popup.menu.add(Menu.NONE, MENU_DUPLICATE, 2, R.string.launcher_menu_duplicate)
        if (ConnectionShortcuts.canPin(this)) popup.menu.add(Menu.NONE, MENU_PIN, 3, R.string.launcher_menu_pin)
        popup.menu.add(Menu.NONE, MENU_DELETE, 4, R.string.launcher_menu_delete)
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_CONNECT -> connect(connection.id)
                MENU_EDIT -> openEditor(connection.id)
                MENU_DUPLICATE -> duplicate(connection)
                MENU_PIN -> if (!ConnectionShortcuts.requestPin(this, connection)) {
                    Toast.makeText(this, R.string.launcher_pin_refused, Toast.LENGTH_LONG).show()
                }
                MENU_DELETE -> confirmDelete(connection)
            }
            true
        }
        popup.show()
    }

    private companion object {
        const val NO_ID = 0L
        const val MENU_CONNECT = 1
        const val MENU_EDIT = 2
        const val MENU_DUPLICATE = 3
        const val MENU_DELETE = 4
        const val MENU_PIN = 5
    }
}
