package io.github.mariusschober.dexvnc.ui.launcher

import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.KeyEvent
import android.view.Menu
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.doOnNextLayout
import androidx.core.view.isVisible
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.mariusschober.dexvnc.R
import io.github.mariusschober.dexvnc.data.AppSettingsStore
import io.github.mariusschober.dexvnc.data.Connection
import io.github.mariusschober.dexvnc.data.ConnectionStore
import io.github.mariusschober.dexvnc.data.ConnectionStores
import io.github.mariusschober.dexvnc.shortcut.ConnectionShortcuts
import io.github.mariusschober.dexvnc.ui.design.DialogLook
import io.github.mariusschober.dexvnc.ui.design.KeyHint
import io.github.mariusschober.dexvnc.ui.design.KeyHints
import io.github.mariusschober.dexvnc.viewer.ViewerActivity

/**
 * Home screen: the saved computers as a grid of tiles, or a welcome screen when there are none.
 *
 * Keyboard: the arrow keys move between tiles (Up from the first row reaches the header), Enter
 * connects, E or F2 edits, Delete removes (after confirmation), Menu or Shift+F10 opens the tile
 * menu, Ctrl+N adds, Ctrl+, opens settings, Ctrl+Q or Esc leaves. Mouse: click connects,
 * right-click or the tile's ⋮ button opens the menu. The bar at the bottom shows these keys.
 *
 * Keys are handled in [dispatchKeyEvent] before the views see them, and the matching key-up is
 * swallowed. That keeps a tile from also reacting to the Enter that the list already handled.
 */
class LauncherActivity : AppCompatActivity() {

    private lateinit var store: ConnectionStore
    private lateinit var listView: RecyclerView
    private lateinit var grid: GridLayoutManager
    private lateinit var listPane: View
    private lateinit var welcome: View
    private lateinit var hints: LinearLayout
    private lateinit var adapter: ConnectionListAdapter

    /** Row to focus after the next list refresh (set by the editor, duplicate and delete). */
    private var pendingFocusId = NO_ID
    private var focusFirstRow = true
    private var lastFocusedId = NO_ID

    /** Key codes whose key-down this activity consumed; their key-up is swallowed as well. */
    private val swallowedKeyUps = HashSet<Int>()

    private val editorResult = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        val id = data?.getLongExtra(ConnectionEditActivity.RESULT_CONNECTION_ID, NO_ID) ?: NO_ID
        if (result.resultCode != RESULT_OK || id == NO_ID) return@registerForActivityResult
        pendingFocusId = id
        // "Save and connect" in the editor: the first connection is one step from the welcome screen.
        if (data?.getBooleanExtra(ConnectionEditActivity.RESULT_CONNECT, false) == true) connect(id)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_launcher)
        findViewById<View>(R.id.launcher_root).applySystemBarInsets()
        store = ConnectionStores.get(this)
        listPane = findViewById(R.id.launcher_list)
        welcome = findViewById(R.id.launcher_empty)
        hints = findViewById(R.id.launcher_hints)
        listView = findViewById(R.id.connection_list)
        grid = GridLayoutManager(this, 1)
        listView.layoutManager = grid
        // As many columns as fit: one tile per ~300 dp, at most four.
        listView.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) updateColumns(right - left)
        }
        adapter = ConnectionListAdapter(
            onActivate = { connect(it.id) },
            onMenu = { anchor, connection -> showMenu(anchor, connection) },
            onFocused = { lastFocusedId = it },
        )
        listView.adapter = adapter
        findViewById<MaterialButton>(R.id.btn_new).setOnClickListener { openEditor(NO_ID) }
        findViewById<MaterialButton>(R.id.btn_settings).setOnClickListener { openSettings() }
        findViewById<MaterialButton>(R.id.btn_welcome_add).setOnClickListener { openEditor(NO_ID) }
        bindWelcomeSteps()
        // Only on a fresh start: a restored activity must not connect again.
        if (savedInstanceState == null) connectOnLaunchIfConfigured()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val connections = store.list()
        val empty = connections.isEmpty()
        listPane.isVisible = !empty
        welcome.isVisible = empty
        renderHints(empty)
        adapter.submitList(connections) { restoreFocus() }
        ConnectionShortcuts.sync(this, connections)
    }

    private fun updateColumns(widthPx: Int) {
        val widthDp = widthPx / resources.displayMetrics.density
        val columns = (widthDp / TILE_MIN_WIDTH_DP).toInt().coerceIn(1, MAX_COLUMNS)
        if (columns != grid.spanCount) listView.post { grid.spanCount = columns }
    }

    private fun bindWelcomeSteps() {
        val steps = listOf(
            Triple(R.id.welcome_step1, R.string.welcome_step1_title, R.string.welcome_step1_body),
            Triple(R.id.welcome_step2, R.string.welcome_step2_title, R.string.welcome_step2_body),
            Triple(R.id.welcome_step3, R.string.welcome_step3_title, R.string.welcome_step3_body),
        )
        steps.forEachIndexed { index, (id, title, body) ->
            val step = findViewById<View>(id)
            step.findViewById<TextView>(R.id.step_number).text = (index + 1).toString()
            step.findViewById<TextView>(R.id.step_title).setText(title)
            step.findViewById<TextView>(R.id.step_body).setText(body)
        }
    }

    /** The keys that work right now, as keycaps along the bottom of the window. */
    private fun renderHints(empty: Boolean) {
        val add = KeyHint(listOf("Ctrl", "N"), getString(R.string.hint_add))
        val settings = KeyHint(listOf("Ctrl", ","), getString(R.string.hint_settings))
        KeyHints.render(
            hints,
            if (empty) {
                listOf(add, settings, KeyHint("Esc", getString(R.string.hint_close)))
            } else {
                listOf(
                    KeyHint("Enter", getString(R.string.hint_connect)),
                    KeyHint("E", getString(R.string.hint_edit)),
                    KeyHint("Del", getString(R.string.hint_delete)),
                    KeyHint(listOf("Shift", "F10"), getString(R.string.hint_more)),
                    add,
                    settings,
                )
            },
        )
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
        // A row that is already laid out takes focus at once, so the next key, even in the same
        // frame, acts on it (RecyclerView scrolls a focused row into view by itself).
        if (!listView.isLayoutRequested && !listView.hasPendingAdapterUpdates()) {
            val row = listView.findViewHolderForAdapterPosition(position)?.itemView
            if (row != null && row.requestFocus()) return
        }
        // Otherwise focus once the RecyclerView has laid out the row (scrollToPosition may need a pass).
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
            KeyEvent.KEYCODE_DPAD_DOWN -> moveFocus(grid.spanCount, vertical = true)
            KeyEvent.KEYCODE_DPAD_UP -> moveFocus(-grid.spanCount, vertical = true)
            KeyEvent.KEYCODE_DPAD_RIGHT -> moveFocus(1, vertical = false)
            KeyEvent.KEYCODE_DPAD_LEFT -> moveFocus(-1, vertical = false)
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

    /**
     * Moves focus by [delta] tiles: ±1 across, ± the column count up and down. Returns false
     * to let the default focus search act: from the header, and Up from the first row (to the header).
     */
    private fun moveFocus(delta: Int, vertical: Boolean): Boolean {
        val count = adapter.itemCount
        if (count == 0) return false
        val current = currentRowPosition()
        if (current < 0) {
            // Focus is in the header: Down enters the grid, everything else is the default search.
            if (!(vertical && delta > 0)) return false
            focusRow(0)
            return true
        }
        val target = current + delta
        when {
            target in 0 until count -> focusRow(target)
            // Up from the first row leaves the grid for the header buttons.
            vertical && target < 0 -> return false
            // Down into a shorter last row lands on its last tile.
            vertical && current / grid.spanCount < (count - 1) / grid.spanCount -> focusRow(count - 1)
        }
        return true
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
        DialogLook.polish(dialog, destructive = true)
        dialog.show()
    }

    private fun showMenu(anchor: View, connection: Connection) {
        // Keep keyboard focus on the tile the menu belongs to (the ⋮ button itself is not focusable).
        (listView.findContainingItemView(anchor) ?: anchor).requestFocus()
        val popup = PopupMenu(this, anchor)
        popup.setForceShowIcon(true)
        val menu = popup.menu
        menu.add(Menu.NONE, MENU_CONNECT, 0, R.string.launcher_menu_connect).setIcon(R.drawable.ic_arrow_forward)
        menu.add(Menu.NONE, MENU_EDIT, 1, R.string.launcher_menu_edit).setIcon(R.drawable.ic_edit)
        menu.add(Menu.NONE, MENU_DUPLICATE, 2, R.string.launcher_menu_duplicate).setIcon(R.drawable.ic_copy)
        if (ConnectionShortcuts.canPin(this)) {
            menu.add(Menu.NONE, MENU_PIN, 3, R.string.launcher_menu_pin).setIcon(R.drawable.ic_pin)
        }
        // Delete is the one destructive item: error colour for its text and icon.
        val error = MaterialColors.getColor(anchor, com.google.android.material.R.attr.colorError)
        val deleteLabel = SpannableString(getString(R.string.launcher_menu_delete)).apply {
            setSpan(ForegroundColorSpan(error), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val deleteIcon: Drawable? = ContextCompat.getDrawable(this, R.drawable.ic_delete)?.mutate()?.apply { setTint(error) }
        menu.add(Menu.NONE, MENU_DELETE, 4, deleteLabel).setIcon(deleteIcon)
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
        const val TILE_MIN_WIDTH_DP = 300f
        const val MAX_COLUMNS = 4
        const val MENU_CONNECT = 1
        const val MENU_EDIT = 2
        const val MENU_DUPLICATE = 3
        const val MENU_DELETE = 4
        const val MENU_PIN = 5
    }
}
