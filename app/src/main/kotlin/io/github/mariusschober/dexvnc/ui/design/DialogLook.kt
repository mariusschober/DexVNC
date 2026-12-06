package io.github.mariusschober.dexvnc.ui.design

import androidx.appcompat.app.AlertDialog
import com.google.android.material.color.MaterialColors

/**
 * The finishing touches every confirmation dialog shares (typography comes from
 * ThemeOverlay.DexVNC.Dialog): keyboard focus starts on the main button, so Enter does what
 * the dialog asks and the focus ring shows which button that is, and a button that removes
 * or ends something is drawn in the error colour.
 */
object DialogLook {
    fun polish(dialog: AlertDialog, destructive: Boolean) {
        dialog.setOnShowListener {
            val positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE) ?: return@setOnShowListener
            if (destructive) {
                positive.setTextColor(MaterialColors.getColor(positive, com.google.android.material.R.attr.colorError))
            }
            positive.requestFocus()
        }
    }
}
