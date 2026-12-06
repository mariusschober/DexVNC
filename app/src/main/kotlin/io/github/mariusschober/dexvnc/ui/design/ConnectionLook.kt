package io.github.mariusschober.dexvnc.ui.design

import android.content.Context
import android.content.res.Configuration
import io.github.mariusschober.dexvnc.R
import io.github.mariusschober.dexvnc.data.Connection
import io.github.mariusschober.dexvnc.data.HostPort

/**
 * How a computer looks wherever it appears (list tile, shortcut icon): its colour, its letter
 * and its address in words.
 */
object ConnectionLook {

    /** Container and content colour of a computer's avatar. */
    data class Tint(val container: Int, val content: Int)

    private val DARK = listOf(
        R.color.avatar_azure_dark to R.color.avatar_on_azure_dark,
        R.color.avatar_violet_dark to R.color.avatar_on_violet_dark,
        R.color.avatar_teal_dark to R.color.avatar_on_teal_dark,
        R.color.avatar_amber_dark to R.color.avatar_on_amber_dark,
        R.color.avatar_rose_dark to R.color.avatar_on_rose_dark,
        R.color.avatar_green_dark to R.color.avatar_on_green_dark,
    )
    private val LIGHT = listOf(
        R.color.avatar_azure_light to R.color.avatar_on_azure_light,
        R.color.avatar_violet_light to R.color.avatar_on_violet_light,
        R.color.avatar_teal_light to R.color.avatar_on_teal_light,
        R.color.avatar_amber_light to R.color.avatar_on_amber_light,
        R.color.avatar_rose_light to R.color.avatar_on_rose_light,
        R.color.avatar_green_light to R.color.avatar_on_green_light,
    )

    /** A stable colour per computer: by id, so renaming keeps it and neighbours differ. */
    fun tint(context: Context, connectionId: Long, dark: Boolean = isDark(context)): Tint {
        val palette = if (dark) DARK else LIGHT
        val (container, content) = palette[Math.floorMod(connectionId - 1, palette.size.toLong()).toInt()]
        return Tint(context.getColor(container), context.getColor(content))
    }

    /** First letter or digit of the name, upper case; the desktop glyph's stand-in is "•". */
    fun initial(connection: Connection): String {
        val source = connection.name.ifBlank { connection.host }
        val first = source.firstOrNull { it.isLetterOrDigit() } ?: return "•"
        return first.uppercase()
    }

    /**
     * Where the computer is, in words: `office.local · screen 1`, `10.0.0.5 · port 3389`,
     * or `ubuntu@server.example.com` through a secure tunnel.
     */
    fun address(context: Context, connection: Connection): String {
        if (connection.sshEnabled) {
            return context.getString(R.string.tile_ssh_address, connection.sshUser, connection.sshHost)
        }
        val host = connection.host.let { if (it.contains(':')) "[$it]" else it }
        return when (val port = connection.port) {
            HostPort.DEFAULT_PORT -> host
            in (HostPort.DEFAULT_PORT + 1)..(HostPort.DEFAULT_PORT + 99) ->
                context.getString(R.string.tile_screen, host, port - HostPort.DEFAULT_PORT)
            else -> context.getString(R.string.tile_port, host, port)
        }
    }

    fun isDark(context: Context): Boolean =
        context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
}
