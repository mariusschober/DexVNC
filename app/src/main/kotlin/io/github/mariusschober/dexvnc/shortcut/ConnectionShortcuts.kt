package io.github.mariusschober.dexvnc.shortcut

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.util.Log
import io.github.mariusschober.dexvnc.R
import io.github.mariusschober.dexvnc.data.Connection
import io.github.mariusschober.dexvnc.data.HostPort
import io.github.mariusschober.dexvnc.viewer.ViewerActivity

/**
 * Shortcuts that open a saved connection through [ConnectActivity]: a pinned one per
 * connection on the (DeX) home screen, and the most recent connections on the app icon's
 * menu. A shortcut stores only the connection id; host and password stay in the encrypted
 * store, so editing a connection never breaks its shortcut.
 */
object ConnectionShortcuts {
    private const val TAG = "DexVNC/Shortcuts"
    private const val MAX_RECENT = 4

    fun shortcutId(connectionId: Long) = "connection-$connectionId"

    fun canPin(context: Context): Boolean = manager(context)?.isRequestPinShortcutSupported == true

    /** Asks the home screen to pin a shortcut. It shows its own confirmation; false if it refused. */
    fun requestPin(context: Context, connection: Connection): Boolean {
        val m = manager(context) ?: return false
        return runCatching { m.requestPinShortcut(info(context, connection, 0), null) }
            .onFailure { Log.w(TAG, "pin refused: $it") }
            .getOrDefault(false)
    }

    /**
     * Brings every shortcut in line with [connections]: recent ones on the app icon, current
     * names on pinned ones, and pinned shortcuts of deleted connections disabled.
     */
    fun sync(context: Context, connections: List<Connection>) {
        val m = manager(context) ?: return
        runCatching {
            val recent = connections.sortedByDescending { it.lastUsed }
                .take(minOf(MAX_RECENT, m.maxShortcutCountPerActivity))
            m.dynamicShortcuts = recent.mapIndexed { rank, c -> info(context, c, rank) }

            val pinned = m.pinnedShortcuts.map { it.id }.toSet()
            val current = connections.filter { shortcutId(it.id) in pinned }.map { info(context, it, 0) }
            if (current.isNotEmpty()) m.updateShortcuts(current)

            val live = connections.map { shortcutId(it.id) }.toSet()
            val gone = pinned.filter { it !in live }
            if (gone.isNotEmpty()) m.disableShortcuts(gone, context.getString(R.string.shortcut_connection_gone))
        }.onFailure { Log.w(TAG, "shortcut sync failed: $it") }
    }

    private fun info(context: Context, c: Connection, rank: Int): ShortcutInfo {
        val label = c.name.ifBlank { HostPort.format(c.host, c.port) }
        return ShortcutInfo.Builder(context, shortcutId(c.id))
            .setShortLabel(label)
            .setLongLabel(context.getString(R.string.shortcut_long_label, label))
            .setIcon(Icon.createWithResource(context, R.mipmap.ic_launcher))
            .setIntent(
                Intent(context, ConnectActivity::class.java)
                    .setAction(Intent.ACTION_VIEW)
                    .putExtra(ViewerActivity.EXTRA_CONNECTION_ID, c.id)
            )
            .setRank(rank)
            .build()
    }

    private fun manager(context: Context): ShortcutManager? = context.getSystemService(ShortcutManager::class.java)
}
