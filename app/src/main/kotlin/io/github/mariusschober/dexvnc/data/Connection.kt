package io.github.mariusschober.dexvnc.data

import android.content.Context

/** A saved VNC server. [password] is plaintext in memory only; stores must encrypt it at rest. */
data class Connection(
    val id: Long = 0,
    val name: String,
    val host: String,
    val port: Int = 5900,
    val password: String? = null,
    val viewOnly: Boolean = false,
    /** AutoSelect picks Tight + quality from measured bandwidth (like TigerVNC). */
    val autoSelect: Boolean = true,
    /** JPEG quality 0–9, used only when [autoSelect] is false. */
    val qualityLevel: Int = 8,
    /** Resize the remote desktop to the viewer window (1:1 pixels). */
    val remoteResize: Boolean = true,
    /** Capture system shortcuts (Alt+Tab, Meta) while the viewer has focus. */
    val captureKeyboard: Boolean = true,
    val lastUsed: Long = 0,
)

interface ConnectionStore {
    /** All connections, most recently used first. */
    fun list(): List<Connection>
    fun get(id: Long): Connection?
    /** Inserts when [Connection.id] == 0 and returns the new id; otherwise updates and returns the id. */
    fun save(connection: Connection): Long
    fun delete(id: Long)
    fun markUsed(id: Long)
}

/** OWNER: launcher agent (STUB: in-memory, replace with an encrypted persistent store). */
object ConnectionStores {
    private val memory = mutableMapOf<Long, Connection>()

    fun get(context: Context): ConnectionStore = object : ConnectionStore {
        override fun list() = memory.values.sortedByDescending { it.lastUsed }
        override fun get(id: Long) = memory[id]
        override fun save(connection: Connection): Long {
            val id = if (connection.id == 0L) (memory.keys.maxOrNull() ?: 0L) + 1 else connection.id
            memory[id] = connection.copy(id = id); return id
        }
        override fun delete(id: Long) { memory.remove(id) }
        override fun markUsed(id: Long) { memory[id]?.let { memory[id] = it.copy(lastUsed = System.currentTimeMillis()) } }
    }
}
