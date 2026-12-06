package io.github.mariusschober.dexvnc.viewer

import android.graphics.drawable.GradientDrawable
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.AttrRes
import androidx.annotation.DrawableRes
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.progressindicator.CircularProgressIndicator
import io.github.mariusschober.dexvnc.R
import io.github.mariusschober.dexvnc.ui.design.ConnectionLook
import io.github.mariusschober.dexvnc.ui.design.KeyHint
import io.github.mariusschober.dexvnc.ui.design.KeyHints

/**
 * The viewer's full-window status screen (layout/viewer_status.xml): shown while connecting
 * and whenever there is no session. One [Model] describes everything on it. [show] may be
 * called every second (countdowns): it only touches views whose content changed, so focus
 * and running animations survive.
 */
class StatusPanel(private val root: View) {

    enum class Tone(@AttrRes val color: Int, @AttrRes val onColor: Int) {
        /** Working on it: the progress ring spins, no badge. */
        BUSY(com.google.android.material.R.attr.colorPrimary, com.google.android.material.R.attr.colorOnPrimary),
        INFO(com.google.android.material.R.attr.colorPrimary, com.google.android.material.R.attr.colorOnPrimary),
        WARNING(R.attr.colorWarning, com.google.android.material.R.attr.colorSurface),
        ERROR(com.google.android.material.R.attr.colorError, com.google.android.material.R.attr.colorOnError),
    }

    enum class StepState { DONE, ACTIVE, PENDING }

    data class Step(val label: String, val state: StepState)

    data class Detail(val label: String, val value: String)

    /** The keys a status screen answers to; each action names one. */
    enum class Key(val label: String, private vararg val codes: Int) {
        ENTER("Enter", KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER),
        ESC("Esc", KeyEvent.KEYCODE_ESCAPE),
        E("E", KeyEvent.KEYCODE_E),
        C("C", KeyEvent.KEYCODE_C),
        R("R", KeyEvent.KEYCODE_R);

        fun matches(keyCode: Int) = keyCode in codes
    }

    class Action(
        val label: String,
        val key: Key,
        @DrawableRes val icon: Int = 0,
        val enabled: Boolean = true,
        val run: () -> Unit,
    )

    data class Model(
        val tone: Tone,
        /** Shown on the avatar's corner unless [tone] is BUSY. */
        @DrawableRes val badge: Int = 0,
        val title: String,
        val subtitle: String = "",
        val message: CharSequence = "",
        val steps: List<Step> = emptyList(),
        val details: List<Detail> = emptyList(),
        val note: String = "",
        /** The raw error, small and selectable, for whoever fixes the server. */
        val technical: String = "",
        /** The main next step: filled button, usually Enter. */
        val primary: Action? = null,
        val secondary: Action? = null,
        /** Close or cancel: a text button, usually Esc. */
        val quiet: Action? = null,
    ) {
        /** In on-screen order, left to right, so the key hints line up with the buttons. */
        val actions: List<Action> get() = listOfNotNull(quiet, secondary, primary)
    }

    private val context = root.context
    private val inflater = LayoutInflater.from(context)
    private val progress: CircularProgressIndicator = root.findViewById(R.id.status_progress)
    private val avatar: TextView = root.findViewById(R.id.status_avatar)
    private val badge: ImageView = root.findViewById(R.id.status_badge)
    private val title: TextView = root.findViewById(R.id.status_title)
    private val subtitle: TextView = root.findViewById(R.id.status_subtitle)
    private val message: TextView = root.findViewById(R.id.status_message)
    private val stepsBox: LinearLayout = root.findViewById(R.id.status_steps)
    private val detailsBox: LinearLayout = root.findViewById(R.id.status_details)
    private val note: TextView = root.findViewById(R.id.status_note)
    private val technical: TextView = root.findViewById(R.id.status_technical)
    private val hints: LinearLayout = root.findViewById(R.id.status_hints)
    private val primary: MaterialButton = root.findViewById(R.id.status_primary)
    private val secondary: MaterialButton = root.findViewById(R.id.status_secondary)
    private val quiet: MaterialButton = root.findViewById(R.id.status_quiet)

    private var current: Model? = null

    val isShowing: Boolean get() = root.visibility == View.VISIBLE

    /** The computer this window is for: its avatar stays the same through every state. */
    fun setComputer(name: String, connectionId: Long) {
        val tint = ConnectionLook.tint(context, connectionId, dark = true)
        avatar.background.mutate().setTint(tint.container)
        avatar.setTextColor(tint.content)
        val first = name.firstOrNull { it.isLetterOrDigit() }
        avatar.text = first?.uppercase() ?: "•"
    }

    fun show(model: Model) {
        val previous = current
        current = model
        root.animate().cancel()
        if (!isShowing) {
            root.alpha = 0f
            root.visibility = View.VISIBLE
        }
        if (root.alpha < 1f) root.animate().alpha(1f).setDuration(FADE_MS).start()

        val busy = model.tone == Tone.BUSY
        progress.visibility = if (busy) View.VISIBLE else View.INVISIBLE
        if (busy || model.badge == 0) {
            badge.visibility = View.GONE
        } else {
            badge.setImageResource(model.badge)
            badge.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color(model.tone.color))
                setStroke(dp(3), color(com.google.android.material.R.attr.colorSurface))
            }
            badge.imageTintList = android.content.res.ColorStateList.valueOf(color(model.tone.onColor))
            badge.visibility = View.VISIBLE
        }

        setText(title, model.title)
        setText(subtitle, model.subtitle)
        setText(message, model.message)
        setText(note, model.note)
        setText(technical, model.technical)

        if (previous?.steps != model.steps) renderSteps(model.steps)
        if (previous?.details != model.details) renderDetails(model.details)

        bind(primary, model.primary)
        bind(secondary, model.secondary)
        bind(quiet, model.quiet)
        // A disabled action (counting down) has no key yet.
        val keys = model.actions.filter { it.enabled }.map { it.key.label to it.label }
        if (previous?.actions?.filter { it.enabled }?.map { it.key.label to it.label } != keys) {
            KeyHints.render(hints, keys.map { (key, label) -> KeyHint(key, label) })
        }
        // A new state starts at the top, a countdown tick keeps the scroll position.
        if (previous == null || previous.title != model.title) root.scrollTo(0, 0)
    }

    fun hide() {
        current = null
        if (!isShowing) return
        root.animate().alpha(0f).setDuration(FADE_MS).withEndAction {
            if (current == null) root.visibility = View.GONE
        }.start()
    }

    /**
     * Keys while the screen shows: Enter, Esc and the letters trigger their action on key-up
     * (the key-down is swallowed too, so nothing reaches a session that starts in between).
     * A focused button keeps Enter and Space for itself.
     */
    fun handleKey(event: KeyEvent): Boolean {
        val model = current ?: return false
        if (!isShowing) return false
        val focused = root.findFocus()
        val onButton = focused is MaterialButton
        if (onButton && (event.keyCode == KeyEvent.KEYCODE_ENTER || event.keyCode == KeyEvent.KEYCODE_SPACE ||
                event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
        ) {
            return false
        }
        if (event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) return false
        val action = model.actions.firstOrNull { it.key.matches(event.keyCode) } ?: return false
        if (event.action == KeyEvent.ACTION_UP && action.enabled) action.run()
        return true
    }

    private fun bind(button: MaterialButton, action: Action?) {
        if (action == null) {
            button.visibility = View.GONE
            button.setOnClickListener(null)
            return
        }
        button.visibility = View.VISIBLE
        if (button.text != action.label) button.text = action.label
        button.isEnabled = action.enabled
        if (action.icon != 0) button.setIconResource(action.icon) else button.icon = null
        button.tooltipText = "${action.label} (${action.key.label})"
        button.setOnClickListener { if (action.enabled) action.run() }
    }

    private fun renderSteps(steps: List<Step>) {
        stepsBox.removeAllViews()
        stepsBox.visibility = if (steps.isEmpty()) View.GONE else View.VISIBLE
        for (step in steps) {
            val row = inflater.inflate(R.layout.viewer_status_step, stepsBox, false)
            row.findViewById<View>(R.id.step_done).visibility = visibleIf(step.state == StepState.DONE)
            row.findViewById<View>(R.id.step_active).visibility = visibleIf(step.state == StepState.ACTIVE)
            row.findViewById<View>(R.id.step_pending).visibility = visibleIf(step.state == StepState.PENDING)
            row.findViewById<TextView>(R.id.step_label).apply {
                text = step.label
                setTextColor(
                    color(
                        if (step.state == StepState.ACTIVE) com.google.android.material.R.attr.colorOnSurface
                        else com.google.android.material.R.attr.colorOnSurfaceVariant,
                    ),
                )
                alpha = if (step.state == StepState.PENDING) 0.6f else 1f
            }
            stepsBox.addView(row)
        }
    }

    private fun renderDetails(details: List<Detail>) {
        detailsBox.removeAllViews()
        detailsBox.visibility = if (details.isEmpty()) View.GONE else View.VISIBLE
        for (detail in details) {
            val box = inflater.inflate(R.layout.viewer_status_detail, detailsBox, false)
            box.findViewById<TextView>(R.id.detail_label).text = detail.label
            box.findViewById<TextView>(R.id.detail_value).text = detail.value
            detailsBox.addView(box)
        }
    }

    private fun setText(view: TextView, text: CharSequence) {
        if (view.text.toString() != text.toString()) view.text = text
        view.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun visibleIf(condition: Boolean) = if (condition) View.VISIBLE else View.GONE

    private fun color(@AttrRes attr: Int): Int = MaterialColors.getColor(root, attr)

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).toInt()

    private companion object {
        const val FADE_MS = 180L
    }
}
