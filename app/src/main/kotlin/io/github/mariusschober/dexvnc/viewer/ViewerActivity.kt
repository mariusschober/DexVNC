package io.github.mariusschober.dexvnc.viewer

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle

/** The remote desktop window. OWNER: coordinator. (Skeleton; full implementation follows.) */
class ViewerActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
    }

    companion object {
        /** Long: id of a saved Connection (ConnectionStores). */
        const val EXTRA_CONNECTION_ID = "connection_id"
        /** Debug builds only: direct host/port and an obfuscated (vncpasswd format) password as hex. */
        const val EXTRA_HOST = "host"
        const val EXTRA_PORT = "port"
        const val EXTRA_PASSWORD_OBF_HEX = "password_obf_hex"

        fun start(context: Context, connectionId: Long) {
            context.startActivity(
                Intent(context, ViewerActivity::class.java)
                    .putExtra(EXTRA_CONNECTION_ID, connectionId)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
