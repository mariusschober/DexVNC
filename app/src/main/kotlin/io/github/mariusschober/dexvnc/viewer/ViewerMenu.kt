package io.github.mariusschober.dexvnc.viewer

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.util.TypedValue
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.mariusschober.dexvnc.R
import io.github.mariusschober.dexvnc.ui.design.KeyHint
import io.github.mariusschober.dexvnc.ui.design.KeyHints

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
    /**
     * Human-readable capture mechanism, e.g. "Android keyboard capture", "Samsung meta keys", "none".
     * Kept for callers; the menu no longer shows it.
     */
    val captureMode: String,
    val statsVisible: Boolean,
    /** The computer's name, shown in the header. Blank shows the app name. */
    val title: String = "",
    /** A status line such as "Connected · 24 ms delay". Blank hides it. */
    val subtitle: String = "",
)

private const val MAX_WIDTH_DP = 460
private const val SIDE_MARGIN_DP = 16

/**
 * The F8 viewer menu: a keyboard-first dialog that is also mouse-clickable.
 *
 * The dialog has no system title. Its header shows the computer's name and a status line with a
 * green dot. Below it, the items are grouped under small headings (View, Keyboard, Connection).
 * Each item has an icon, a title, a one-line explanation and its key on the right, drawn as a keycap.
 * The selected item gets a rounded highlight. Disconnect is drawn in the error colour. A hint bar at
 * the bottom names the keys.
 *
 * Keys: Up/Down move between items (headings are skipped), Enter runs the selected item, and each
 * item's letter runs it directly (F, S, R, K, C, 8, L, D). Esc or F8 closes the menu. Only one menu is
 * shown at a time, so [show] is ignored while one is up. Actions run after the dialog has closed, so
 * focus is back on the viewer first.
 */
object ViewerMenu {

    private var open: MenuDialog? = null

    fun show(activity: Activity, state: ViewerMenuState, actions: ViewerMenuActions) {
        if (open?.isShowing == true) return
        if (activity.isFinishing || activity.isDestroyed) return
        val menu = MenuDialog(activity, state, buildItems(activity, state, actions)) { gone ->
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
                subtitle = text(
                    if (state.fullscreen) R.string.viewer_menu_exit_fullscreen_sub else R.string.viewer_menu_fullscreen_sub,
                ),
                icon = if (state.fullscreen) R.drawable.ic_fullscreen_exit else R.drawable.ic_fullscreen,
                accelerator = "F",
                keyCode = KeyEvent.KEYCODE_F,
                heading = R.string.viewer_menu_section_view,
                action = actions::toggleFullscreen,
            ),
            MenuItem(
                title = text(if (state.statsVisible) R.string.viewer_menu_hide_stats else R.string.viewer_menu_show_stats),
                subtitle = text(R.string.viewer_menu_stats_sub),
                icon = R.drawable.ic_chart,
                accelerator = "S",
                keyCode = KeyEvent.KEYCODE_S,
                action = actions::toggleStats,
            ),
            MenuItem(
                title = text(R.string.viewer_menu_refresh),
                subtitle = text(R.string.viewer_menu_refresh_sub),
                icon = R.drawable.ic_refresh,
                accelerator = "R",
                keyCode = KeyEvent.KEYCODE_R,
                action = actions::refresh,
            ),
            MenuItem(
                title = text(if (state.captureActive) R.string.viewer_menu_release_capture else R.string.viewer_menu_capture),
                subtitle = text(
                    if (state.captureActive) R.string.viewer_menu_release_capture_sub else R.string.viewer_menu_capture_sub,
                ),
                icon = R.drawable.ic_keyboard,
                accelerator = "K",
                keyCode = KeyEvent.KEYCODE_K,
                heading = R.string.viewer_menu_section_keyboard,
                action = actions::toggleKeyboardCapture,
            ),
            MenuItem(
                title = text(R.string.viewer_menu_ctrl_alt_del),
                subtitle = null,
                icon = R.drawable.ic_keyboard,
                accelerator = "C",
                keyCode = KeyEvent.KEYCODE_C,
                action = actions::sendCtrlAltDel,
            ),
            MenuItem(
                title = text(R.string.viewer_menu_send_f8),
                subtitle = text(R.string.viewer_menu_send_f8_sub),
                icon = R.drawable.ic_keyboard,
                accelerator = "8",
                keyCode = KeyEvent.KEYCODE_8,
                action = actions::sendF8,
            ),
            MenuItem(
                title = text(R.string.viewer_menu_latency),
                subtitle = text(R.string.viewer_menu_latency_sub),
                icon = R.drawable.ic_timer,
                accelerator = "L",
                keyCode = KeyEvent.KEYCODE_L,
                heading = R.string.viewer_menu_section_connection,
                action = actions::runLatencyTest,
            ),
            MenuItem(
                title = text(R.string.viewer_menu_disconnect),
                subtitle = text(R.string.viewer_menu_disconnect_sub),
                icon = R.drawable.ic_power,
                accelerator = "D",
                keyCode = KeyEvent.KEYCODE_D,
                destructive = true,
                action = actions::disconnect,
            ),
        )
    }
}

private class MenuItem(
    val title: String,
    /** One line under the title. Null hides it. */
    val subtitle: String?,
    /** Drawable resource for the icon at the start of the row. */
    val icon: Int,
    /** Shown on the right; also the key that runs the item. */
    val accelerator: String,
    val keyCode: Int,
    /** String resource for a heading shown above this item, when it starts a group. */
    val heading: Int? = null,
    /** Destructive items keep the error colour, also when selected. */
    val destructive: Boolean = false,
    val action: () -> Unit,
)

/** An item's row view, its icon, and the tint it has when not selected. */
private class Row(val view: View, val icon: ImageView, val idleTint: Int)

/** One open menu: the dialog, its rows and the keyboard state. */
private class MenuDialog(
    private val activity: Activity,
    private val state: ViewerMenuState,
    private val items: List<MenuItem>,
    private val onGone: (MenuDialog) -> Unit,
) {
    private val dialog: AlertDialog
    /** Item rows only. Section headings are not in here, so Up and Down skip them. */
    private val rows = ArrayList<Row>(items.size)
    private val selectedIconTint: Int
    private val normalIconTint: Int
    private val errorColor: Int
    private var selected = 0

    /** Key whose press is waiting for its release. See [press]. */
    private var pendingKey = KeyEvent.KEYCODE_UNKNOWN

    private val modifierMask = KeyEvent.META_CTRL_MASK or KeyEvent.META_ALT_MASK or KeyEvent.META_META_MASK

    val isShowing: Boolean
        get() = dialog.isShowing && !activity.isDestroyed

    init {
        val builder = MaterialAlertDialogBuilder(activity)
        val context = builder.context
        val inflater = LayoutInflater.from(context)
        val content = inflater.inflate(R.layout.viewer_menu_content, null)
        bindHeader(content)

        selectedIconTint = themeColor(context, com.google.android.material.R.attr.colorOnSecondaryContainer)
        normalIconTint = themeColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant)
        errorColor = themeColor(context, com.google.android.material.R.attr.colorError)

        val list = content.findViewById<LinearLayout>(R.id.viewer_menu_items)
        items.forEachIndexed { index, item ->
            item.heading?.let { list.addView(inflateHeading(inflater, list, it)) }
            rows += inflateRow(inflater, list, item, index)
        }

        KeyHints.render(
            content.findViewById<LinearLayout>(R.id.viewer_menu_hints),
            listOf(
                KeyHint(listOf("↑", "↓"), activity.getString(R.string.viewer_menu_hint_move)),
                KeyHint("Enter", activity.getString(R.string.viewer_menu_hint_choose)),
                KeyHint("Esc", activity.getString(R.string.viewer_menu_hint_close)),
            ),
        )

        dialog = builder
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

    /** Highlights row [index]: the rounded selection background, and the icon in the selected colour. */
    private fun select(index: Int, scroll: Boolean) {
        selected = index
        rows.forEachIndexed { i, row ->
            val isSelected = i == index
            row.view.setBackgroundResource(if (isSelected) R.drawable.bg_menu_selected else 0)
            row.icon.imageTintList = ColorStateList.valueOf(if (isSelected) selectedIconTint else row.idleTint)
        }
        if (scroll) {
            val row = rows[index].view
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

    /** Fills the header: the computer's name over an optional status line. */
    private fun bindHeader(content: View) {
        content.findViewById<TextView>(R.id.viewer_menu_header_title).text =
            state.title.ifBlank { activity.getString(R.string.viewer_menu_title) }
        content.findViewById<TextView>(R.id.viewer_menu_header_subtitle).apply {
            if (state.subtitle.isBlank()) {
                visibility = View.GONE
            } else {
                text = state.subtitle
                visibility = View.VISIBLE
            }
        }
    }

    private fun inflateHeading(inflater: LayoutInflater, list: ViewGroup, heading: Int): View {
        val view = inflater.inflate(R.layout.viewer_menu_section, list, false) as TextView
        view.text = activity.getString(heading)
        return view
    }

    private fun inflateRow(inflater: LayoutInflater, list: ViewGroup, item: MenuItem, index: Int): Row {
        val row = inflater.inflate(R.layout.viewer_menu_item, list, false)
        val icon = row.findViewById<ImageView>(R.id.viewer_menu_item_icon)
        val title = row.findViewById<TextView>(R.id.viewer_menu_item_title)
        icon.setImageResource(item.icon)
        title.text = item.title
        row.findViewById<TextView>(R.id.viewer_menu_item_key).text = item.accelerator
        item.subtitle?.let { subtitle ->
            row.findViewById<TextView>(R.id.viewer_menu_item_subtitle).apply {
                text = subtitle
                visibility = View.VISIBLE
            }
        }
        val idleTint = if (item.destructive) errorColor else normalIconTint
        if (item.destructive) title.setTextColor(errorColor)
        icon.imageTintList = ColorStateList.valueOf(idleTint)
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
        return Row(row, icon, idleTint)
    }

    private fun themeColor(context: Context, attr: Int): Int =
        MaterialColors.getColor(context, attr, Color.TRANSPARENT)

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        activity.resources.displayMetrics,
    ).toInt()
}
