package io.github.mariusschober.dexvnc.viewer

import android.app.Activity
import android.graphics.Color
import android.graphics.Rect
import android.util.TypedValue
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.mariusschober.dexvnc.R

/** Actions offered by the F8 viewer menu. Implemented by ViewerActivity. */
interface ViewerMenuActions {
    fun toggleFullscreen()
    fun toggleKeyboardCapture()
    fun sendCtrlAltDel()
    fun sendF8()
    fun toggleStats()
    fun runLatencyTest()
    fun refresh()
    fun disconnect()
}

data class ViewerMenuState(
    val fullscreen: Boolean,
    val captureActive: Boolean,
    /** Human-readable capture mechanism, e.g. "Android keyboard capture", "Samsung meta keys", "none". */
    val captureMode: String,
    val statsVisible: Boolean,
)

private const val MAX_WIDTH_DP = 420
private const val SIDE_MARGIN_DP = 16

/**
 * The F8 viewer menu: a keyboard-first dialog that is also mouse-clickable.
 *
 * Keys: Up/Down move, Enter runs the selected item, and each item's letter runs it directly
 * (F, K, C, 8, S, L, R, D). Esc or F8 closes the menu. Only one menu is shown at a time, so [show] is
 * ignored while one is up. Actions run after the dialog has closed, so focus is back on the viewer first.
 */
object ViewerMenu {

    private var open: MenuDialog? = null

    fun show(activity: Activity, state: ViewerMenuState, actions: ViewerMenuActions) {
        if (open?.isShowing == true) return
        if (activity.isFinishing || activity.isDestroyed) return
        val menu = MenuDialog(activity, buildItems(activity, state, actions)) { gone ->
            if (open === gone) open = null
        }
        open = menu
        menu.show()
    }

    private fun buildItems(activity: Activity, state: ViewerMenuState, actions: ViewerMenuActions): List<MenuItem> {
        fun text(id: Int): String = activity.getString(id)
        return listOf(
            MenuItem(
                title = text(if (state.fullscreen) R.string.viewer_menu_exit_fullscreen else R.string.viewer_menu_fullscreen),
                subtitle = null,
                accelerator = "F",
                keyCode = KeyEvent.KEYCODE_F,
                action = actions::toggleFullscreen,
            ),
            MenuItem(
                title = text(if (state.captureActive) R.string.viewer_menu_release_capture else R.string.viewer_menu_capture),
                subtitle = state.captureMode,
                accelerator = "K",
                keyCode = KeyEvent.KEYCODE_K,
                action = actions::toggleKeyboardCapture,
            ),
            MenuItem(
                title = text(R.string.viewer_menu_ctrl_alt_del),
                subtitle = null,
                accelerator = "C",
                keyCode = KeyEvent.KEYCODE_C,
                action = actions::sendCtrlAltDel,
            ),
            MenuItem(
                title = text(R.string.viewer_menu_send_f8),
                subtitle = null,
                accelerator = "8",
                keyCode = KeyEvent.KEYCODE_8,
                action = actions::sendF8,
            ),
            MenuItem(
                title = text(if (state.statsVisible) R.string.viewer_menu_hide_stats else R.string.viewer_menu_show_stats),
                subtitle = null,
                accelerator = "S",
                keyCode = KeyEvent.KEYCODE_S,
                action = actions::toggleStats,
            ),
            MenuItem(
                title = text(R.string.viewer_menu_latency),
                subtitle = null,
                accelerator = "L",
                keyCode = KeyEvent.KEYCODE_L,
                action = actions::runLatencyTest,
            ),
            MenuItem(
                title = text(R.string.viewer_menu_refresh),
                subtitle = null,
                accelerator = "R",
                keyCode = KeyEvent.KEYCODE_R,
                action = actions::refresh,
            ),
            MenuItem(
                title = text(R.string.viewer_menu_disconnect),
                subtitle = null,
                accelerator = "D",
                keyCode = KeyEvent.KEYCODE_D,
                action = actions::disconnect,
            ),
        )
    }
}

private class MenuItem(
    val title: String,
    val subtitle: String?,
    /** Shown on the right; also the key that runs the item. */
    val accelerator: String,
    val keyCode: Int,
    val action: () -> Unit,
)

/** One open menu: the dialog, its rows and the keyboard state. */
private class MenuDialog(
    private val activity: Activity,
    private val items: List<MenuItem>,
    private val onGone: (MenuDialog) -> Unit,
) {
    private val dialog: AlertDialog
    private val rows = ArrayList<View>(items.size)
    private val selectedColor: Int
    private var selected = 0

    /** Key whose press is waiting for its release. See [press]. */
    private var pendingKey = KeyEvent.KEYCODE_UNKNOWN

    private val modifierMask = KeyEvent.META_CTRL_MASK or KeyEvent.META_ALT_MASK or KeyEvent.META_META_MASK

    val isShowing: Boolean
        get() = dialog.isShowing && !activity.isDestroyed

    init {
        val builder = MaterialAlertDialogBuilder(activity)
        val inflater = LayoutInflater.from(builder.context)
        val content = inflater.inflate(R.layout.viewer_menu_content, null)
        val list = content.findViewById<LinearLayout>(R.id.viewer_menu_items)
        selectedColor = MaterialColors.getColor(
            builder.context,
            com.google.android.material.R.attr.colorSecondaryContainer,
            Color.TRANSPARENT,
        )
        items.forEachIndexed { index, item -> rows += inflateRow(inflater, list, item, index) }
        dialog = builder
            .setTitle(R.string.viewer_menu_title)
            .setView(content)
            .setOnKeyListener { _, keyCode, event -> onKey(keyCode, event) }
            .create()
        dialog.setOnDismissListener { onGone(this) }
    }

    fun show() {
        dialog.show()
        // Keep the menu compact on large (DeX) windows instead of stretching it across the screen.
        val windowWidth = activity.windowManager.currentWindowMetrics.bounds.width()
        val width = minOf(dp(MAX_WIDTH_DP), windowWidth - dp(2 * SIDE_MARGIN_DP))
        dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        select(0, scroll = false)
    }

    private fun onKey(keyCode: Int, event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_UP) return false
        val down = event.action == KeyEvent.ACTION_DOWN
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (down) move(-1)
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (down) move(1)
                return true
            }
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_DPAD_CENTER ->
                return press(keyCode, event) { activate(selected) }
            KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_F8 ->
                return press(keyCode, event) { dialog.dismiss() }
        }
        val index = items.indexOfFirst { it.keyCode == keyCode }
        if (index < 0) return false
        // Ctrl, Alt or Meta combinations are not accelerators: Ctrl+C must not send Ctrl+Alt+Del.
        if (down && (event.metaState and modifierMask) != 0) return false
        return press(keyCode, event) { activate(index) }
    }

    /**
     * Acts on key-up. If the dialog closed on key-down, the matching key-up would reach the viewer
     * without its press. Key-down only remembers the press, and repeats are ignored.
     */
    private fun press(keyCode: Int, event: KeyEvent, onRelease: () -> Unit): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.repeatCount == 0) pendingKey = keyCode
        } else if (pendingKey == keyCode) {
            pendingKey = KeyEvent.KEYCODE_UNKNOWN
            onRelease()
        }
        return true
    }

    private fun move(step: Int) {
        select((selected + step + rows.size) % rows.size, scroll = true)
    }

    private fun select(index: Int, scroll: Boolean) {
        selected = index
        rows.forEachIndexed { i, row ->
            row.setBackgroundColor(if (i == index) selectedColor else Color.TRANSPARENT)
        }
        if (scroll) {
            val row = rows[index]
            row.requestRectangleOnScreen(Rect(0, 0, row.width, row.height), false)
        }
    }

    private fun activate(index: Int) {
        val action = items[index].action
        dialog.dismiss()
        // Run once the dialog window is gone, so focus is back on the viewer first.
        activity.window.decorView.post {
            if (!activity.isDestroyed) action()
        }
    }

    private fun inflateRow(inflater: LayoutInflater, list: ViewGroup, item: MenuItem, index: Int): View {
        val row = inflater.inflate(R.layout.viewer_menu_item, list, false)
        row.findViewById<TextView>(R.id.viewer_menu_item_title).text = item.title
        row.findViewById<TextView>(R.id.viewer_menu_item_key).text = item.accelerator
        item.subtitle?.let { subtitle ->
            row.findViewById<TextView>(R.id.viewer_menu_item_subtitle).apply {
                text = subtitle
                visibility = View.VISIBLE
            }
        }
        row.setOnClickListener { activate(index) }
        row.setOnHoverListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_HOVER_ENTER ||
                event.actionMasked == MotionEvent.ACTION_HOVER_MOVE
            ) {
                select(index, scroll = false)
            }
            true
        }
        list.addView(row)
        return row
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        activity.resources.displayMetrics,
    ).toInt()
}
