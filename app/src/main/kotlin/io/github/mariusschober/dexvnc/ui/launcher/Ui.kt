package io.github.mariusschober.dexvnc.ui.launcher

import android.text.Editable
import android.text.TextWatcher
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.textfield.TextInputEditText
import io.github.mariusschober.dexvnc.R
import io.github.mariusschober.dexvnc.data.HostPortError

/** Pads [this] by the system bars, cutouts and IME so no content sits under them. */
internal fun View.applySystemBarInsets() {
    ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
        val bars = insets.getInsets(
            WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout() or
                WindowInsetsCompat.Type.ime(),
        )
        view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
        WindowInsetsCompat.CONSUMED
    }
}

internal fun TextInputEditText.onTextChanged(block: (String) -> Unit) {
    addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) = block(s?.toString().orEmpty())
    })
}

internal fun HostPortError.messageRes(): Int = when (this) {
    HostPortError.EMPTY_HOST -> R.string.hostport_error_empty
    HostPortError.HAS_SPACES -> R.string.hostport_error_spaces
    HostPortError.INVALID_HOST -> R.string.hostport_error_host
    HostPortError.INVALID_IPV6 -> R.string.hostport_error_ipv6
    HostPortError.UNCLOSED_BRACKET -> R.string.hostport_error_bracket
    HostPortError.BAD_BRACKET_SUFFIX -> R.string.hostport_error_suffix
    HostPortError.MISSING_PORT -> R.string.hostport_error_missing_port
    HostPortError.INVALID_PORT -> R.string.hostport_error_port
}
