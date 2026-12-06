package io.github.mariusschober.dexvnc.shortcut

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import io.github.mariusschober.dexvnc.BuildConfig
import io.github.mariusschober.dexvnc.R
import io.github.mariusschober.dexvnc.data.ConnectionStores
import io.github.mariusschober.dexvnc.ui.launcher.LauncherActivity
import io.github.mariusschober.dexvnc.viewer.ViewerActivity

/**
 * Entry point of home-screen and app-icon shortcuts (and of scripts/deploy.sh in debug
 * builds). It has no window: it opens the viewer in a task of its own, sized to fill the
 * display in DeX (see [ViewerActivity.start]), and finishes. A shortcut whose connection
 * was deleted opens the launcher instead.
 */
class ConnectActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getLongExtra(ViewerActivity.EXTRA_CONNECTION_ID, 0L)
        val store = ConnectionStores.get(this)
        when {
            id != 0L && store.get(id) != null -> {
                store.markUsed(id)
                ViewerActivity.start(this, intent.extras)
            }
            // Debug builds only: the scripted dev loop passes host, port and password directly.
            id == 0L && BuildConfig.DEBUG && intent.hasExtra(ViewerActivity.EXTRA_HOST) ->
                ViewerActivity.start(this, intent.extras)
            else -> {
                Toast.makeText(this, R.string.shortcut_connection_gone, Toast.LENGTH_LONG).show()
                startActivity(Intent(this, LauncherActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        finish()
    }
}
