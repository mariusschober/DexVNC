package io.github.mariusschober.dexvnc.data

import android.content.Context
import android.util.Log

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
    /**
     * Reach the VNC server through an SSH tunnel authenticated with the phone's Keystore key
     * ([io.github.mariusschober.dexvnc.ssh.SshKeys]). [host]/[port] are then the VNC address
     * as seen from the SSH server, usually 127.0.0.1 and 5900 + display.
     */
    val sshEnabled: Boolean = false,
    val sshHost: String = "",
    val sshPort: Int = 22,
    val sshUser: String = "",
    /** Pinned SSH host key as "SHA256:<base64>" (OpenSSH fingerprint). Empty: trust on first connect. */
    val sshHostKey: String = "",
) {
    /** Redacted, so logging a connection never prints its password. */
    override fun toString(): String =
        "Connection(id=$id, name=$name, host=$host, port=$port, " +
            "password=${if (password == null) "none" else "set"}, viewOnly=$viewOnly, " +
            "autoSelect=$autoSelect, qualityLevel=$qualityLevel, remoteResize=$remoteResize, " +
            "captureKeyboard=$captureKeyboard, lastUsed=$lastUsed, " +
            "ssh=${if (sshEnabled) "$sshUser@$sshHost:$sshPort" else "off"})"
}

interface ConnectionStore {
    /** All connections, most recently used first. */
    fun list(): List<Connection>
    fun get(id: Long): Connection?
    /** Inserts when [Connection.id] == 0 and returns the new id; otherwise updates and returns the id. */
    fun save(connection: Connection): Long
    fun delete(id: Long)
    fun markUsed(id: Long)
}

/**
 * Process-wide connection store. [get] always returns the same instance, backed by the
 * application context.
 */
object ConnectionStores {
    private val lock = Any()
    private var instance: ConnectionStore? = null

    fun get(context: Context): ConnectionStore = synchronized(lock) {
        instance ?: PrefsConnectionStore(context.applicationContext).also { instance = it }
    }
}

private const val CONNECTIONS_FILE = "connections"
private const val CONNECTIONS_KEY = "list"
private const val STORE_TAG = "DexVNC/Store"

/**
 * Entries live in SharedPreferences as one JSON array (see [ConnectionJson]). Passwords are
 * stored only as [SecretBox] blobs. The decrypted list is cached in memory after the first
 * access. Every method is synchronized, and writes use apply().
 */
private class PrefsConnectionStore(private val appContext: Context) : ConnectionStore {

    private class Entry(val connection: Connection, val blob: String?)

    private val lock = Any()
    private val prefs by lazy { appContext.getSharedPreferences(CONNECTIONS_FILE, Context.MODE_PRIVATE) }
    private var entries: LinkedHashMap<Long, Entry>? = null

    override fun list(): List<Connection> = synchronized(lock) {
        loaded().values.map { it.connection }.sortedWith(ORDER)
    }

    override fun get(id: Long): Connection? = synchronized(lock) {
        loaded()[id]?.connection
    }

    override fun save(connection: Connection): Long = synchronized(lock) {
        val map = loaded()
        val id = if (connection.id == 0L) (map.keys.maxOrNull() ?: 0L) + 1 else connection.id
        // Encrypt before touching the map: if the Keystore fails, nothing changes.
        val blob = connection.password?.let { SecretBox.encrypt(it) }
        map[id] = Entry(connection.copy(id = id), blob)
        persist(map)
        id
    }

    override fun delete(id: Long) {
        synchronized(lock) {
            val map = loaded()
            if (map.remove(id) != null) persist(map)
        }
    }

    override fun markUsed(id: Long) {
        synchronized(lock) {
            val map = loaded()
            val entry = map[id] ?: return@synchronized
            map[id] = Entry(entry.connection.copy(lastUsed = System.currentTimeMillis()), entry.blob)
            persist(map)
        }
    }

    private fun loaded(): LinkedHashMap<Long, Entry> {
        entries?.let { return it }
        val map = LinkedHashMap<Long, Entry>()
        val raw = prefs.getString(CONNECTIONS_KEY, null)
        if (raw != null) {
            val stored = try {
                ConnectionJson.decode(raw)
            } catch (e: IllegalArgumentException) {
                Log.w(STORE_TAG, "Saved connections are unreadable; starting with an empty list")
                emptyList()
            }
            for (item in stored) {
                val password = item.pw?.let { decryptOrWarn(item.id, it) }
                map[item.id] = Entry(item.toConnection(password), item.pw)
            }
        }
        entries = map
        return map
    }

    private fun decryptOrWarn(id: Long, blob: String): String? =
        SecretBox.decrypt(blob) ?: run {
            Log.w(STORE_TAG, "Password of connection $id is unavailable; it must be entered again")
            null
        }

    private fun persist(map: Map<Long, Entry>) {
        val json = ConnectionJson.encode(map.values.map { it.connection.toStored(it.blob) })
        prefs.edit().putString(CONNECTIONS_KEY, json).apply()
    }

    private companion object {
        val ORDER: Comparator<Connection> = compareByDescending<Connection> { it.lastUsed }
            .thenBy { it.name.lowercase() }
            .thenBy { it.id }
    }
}

/** Maps for the store; [blob] is the encrypted password. Internal so JVM tests can check every field. */
internal fun Connection.toStored(blob: String?): StoredConnection = StoredConnection(
    id = id,
    name = name,
    host = host,
    port = port,
    pw = blob,
    viewOnly = viewOnly,
    autoSelect = autoSelect,
    qualityLevel = qualityLevel,
    remoteResize = remoteResize,
    captureKeyboard = captureKeyboard,
    lastUsed = lastUsed,
    sshEnabled = sshEnabled,
    sshHost = sshHost,
    sshPort = sshPort,
    sshUser = sshUser,
    sshHostKey = sshHostKey,
)

internal fun StoredConnection.toConnection(password: String?): Connection = Connection(
    id = id,
    name = name,
    host = host,
    port = port,
    password = password,
    viewOnly = viewOnly,
    autoSelect = autoSelect,
    qualityLevel = qualityLevel,
    remoteResize = remoteResize,
    captureKeyboard = captureKeyboard,
    lastUsed = lastUsed,
    sshEnabled = sshEnabled,
    sshHost = sshHost,
    sshPort = sshPort,
    sshUser = sshUser,
    sshHostKey = sshHostKey,
)
