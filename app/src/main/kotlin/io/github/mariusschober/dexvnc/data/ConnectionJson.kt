package io.github.mariusschober.dexvnc.data

/**
 * Persisted shape of one connection. [pw] is the encrypted password blob (see [SecretBox]) or
 * null. Plaintext passwords never reach this layer. The ssh fields mirror [Connection].
 */
data class StoredConnection(
    val id: Long,
    val name: String,
    val host: String,
    val port: Int,
    val pw: String? = null,
    val viewOnly: Boolean = false,
    val autoSelect: Boolean = true,
    val qualityLevel: Int = 8,
    val remoteResize: Boolean = true,
    val captureKeyboard: Boolean = true,
    val lastUsed: Long = 0,
    val sshEnabled: Boolean = false,
    val sshHost: String = "",
    val sshPort: Int = SshEndpoint.DEFAULT_PORT,
    val sshUser: String = "",
    val sshHostKey: String = "",
)

/**
 * Pure JSON for the connection store: one array of flat objects. It is hand-written because
 * org.json is stubbed in JVM unit tests. Unknown keys are ignored on read, entries without a
 * usable id or host are skipped, and malformed documents throw [IllegalArgumentException]
 * whose message never echoes the document.
 */
object ConnectionJson {
    private const val DEFAULT_PORT = 5900
    private const val DEFAULT_QUALITY = 8
    private const val MAX_DEPTH = 32

    fun encode(items: List<StoredConnection>): String = buildString {
        append('[')
        items.forEachIndexed { index, item ->
            if (index > 0) append(',')
            appendObject(item)
        }
        append(']')
    }

    fun decode(text: String): List<StoredConnection> {
        val root = JsonReader(text).readDocument()
        val array = root as? List<*>
            ?: throw IllegalArgumentException("connection list is not a JSON array")
        return array.mapNotNull { element -> (element as? Map<*, *>)?.let(::toStored) }
    }

    private fun StringBuilder.appendObject(item: StoredConnection) {
        append('{')
        var first = true
        fun field(key: String, rawValue: String) {
            if (!first) append(',')
            first = false
            append(jsonString(key))
            append(':')
            append(rawValue)
        }
        field("id", item.id.toString())
        field("name", jsonString(item.name))
        field("host", jsonString(item.host))
        field("port", item.port.toString())
        item.pw?.let { field("pw", jsonString(it)) }
        field("viewOnly", item.viewOnly.toString())
        field("autoSelect", item.autoSelect.toString())
        field("qualityLevel", item.qualityLevel.toString())
        field("remoteResize", item.remoteResize.toString())
        field("captureKeyboard", item.captureKeyboard.toString())
        field("lastUsed", item.lastUsed.toString())
        field("sshEnabled", item.sshEnabled.toString())
        field("sshHost", jsonString(item.sshHost))
        field("sshPort", item.sshPort.toString())
        field("sshUser", jsonString(item.sshUser))
        field("sshHostKey", jsonString(item.sshHostKey))
        append('}')
    }

    private fun jsonString(value: String): String {
        val out = StringBuilder(value.length + 2)
        out.append('"')
        for (c in value) {
            when {
                c == '"' -> out.append("\\\"")
                c == '\\' -> out.append("\\\\")
                c == '\n' -> out.append("\\n")
                c == '\r' -> out.append("\\r")
                c == '\t' -> out.append("\\t")
                c == '\b' -> out.append("\\b")
                c == '\u000C' -> out.append("\\f")
                c < ' ' -> out.append("\\u").append(c.code.toString(16).padStart(4, '0'))
                else -> out.append(c)
            }
        }
        out.append('"')
        return out.toString()
    }

    private fun toStored(obj: Map<*, *>): StoredConnection? {
        val id = (obj["id"] as? Number)?.toLong()?.takeIf { it > 0 } ?: return null
        // Values are returned exactly as stored; trimming and validation belong to the editor.
        val host = (obj["host"] as? String)?.takeIf { it.isNotBlank() } ?: return null
        val name = (obj["name"] as? String)?.takeIf { it.isNotBlank() } ?: host
        val port = (obj["port"] as? Number)?.toLong()?.takeIf { it in 1L..65535L }?.toInt()
            ?: DEFAULT_PORT
        return StoredConnection(
            id = id,
            name = name,
            host = host,
            port = port,
            pw = (obj["pw"] as? String)?.takeIf { it.isNotEmpty() },
            viewOnly = obj["viewOnly"] as? Boolean ?: false,
            autoSelect = obj["autoSelect"] as? Boolean ?: true,
            qualityLevel = (obj["qualityLevel"] as? Number)?.toLong()?.coerceIn(0L, 9L)?.toInt()
                ?: DEFAULT_QUALITY,
            remoteResize = obj["remoteResize"] as? Boolean ?: true,
            captureKeyboard = obj["captureKeyboard"] as? Boolean ?: true,
            lastUsed = (obj["lastUsed"] as? Number)?.toLong() ?: 0L,
            // Entries saved before the SSH tunnel existed have none of these keys: they keep the defaults.
            sshEnabled = obj["sshEnabled"] as? Boolean ?: false,
            sshHost = obj["sshHost"] as? String ?: "",
            sshPort = (obj["sshPort"] as? Number)?.toLong()?.takeIf { it in 1L..65535L }?.toInt()
                ?: SshEndpoint.DEFAULT_PORT,
            sshUser = obj["sshUser"] as? String ?: "",
            sshHostKey = obj["sshHostKey"] as? String ?: "",
        )
    }

    /**
     * Minimal RFC 8259 reader. Objects become [LinkedHashMap], arrays [ArrayList], integers
     * [Long] (or [Double] when they overflow), and the literals Boolean and null.
     */
    private class JsonReader(private val text: String) {
        private var pos = 0

        fun readDocument(): Any? {
            val value = readValue(0)
            skipWhitespace()
            if (pos != text.length) fail("unexpected data after the document")
            return value
        }

        private fun readValue(depth: Int): Any? {
            if (depth > MAX_DEPTH) fail("nesting too deep")
            skipWhitespace()
            val c = peek() ?: fail("unexpected end of input")
            return when (c) {
                '{' -> readObject(depth + 1)
                '[' -> readArray(depth + 1)
                '"' -> readString()
                't' -> readWord("true", true)
                'f' -> readWord("false", false)
                'n' -> readWord("null", null)
                else -> if (c == '-' || c in '0'..'9') readNumber() else fail("unexpected character")
            }
        }

        private fun readObject(depth: Int): Map<String, Any?> {
            expect('{')
            val result = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek() == '}') {
                pos++
                return result
            }
            while (true) {
                skipWhitespace()
                val key = readString()
                skipWhitespace()
                expect(':')
                result[key] = readValue(depth)
                skipWhitespace()
                when (next()) {
                    ',' -> continue
                    '}' -> return result
                    else -> fail("expected ',' or '}'")
                }
            }
        }

        private fun readArray(depth: Int): List<Any?> {
            expect('[')
            val result = ArrayList<Any?>()
            skipWhitespace()
            if (peek() == ']') {
                pos++
                return result
            }
            while (true) {
                result.add(readValue(depth))
                skipWhitespace()
                when (next()) {
                    ',' -> continue
                    ']' -> return result
                    else -> fail("expected ',' or ']'")
                }
            }
        }

        private fun readString(): String {
            expect('"')
            val out = StringBuilder()
            while (true) {
                val c = next()
                when {
                    c == '"' -> return out.toString()
                    c == '\\' -> out.append(readEscape())
                    c < ' ' -> fail("control character in string")
                    else -> out.append(c)
                }
            }
        }

        private fun readEscape(): Char = when (next()) {
            '"' -> '"'
            '\\' -> '\\'
            '/' -> '/'
            'b' -> '\b'
            'f' -> '\u000C'
            'n' -> '\n'
            'r' -> '\r'
            't' -> '\t'
            'u' -> readHex4()
            else -> fail("invalid escape")
        }

        private fun readHex4(): Char {
            var code = 0
            repeat(4) { code = code * 16 + hexValue(next()) }
            return code.toChar()
        }

        private fun hexValue(c: Char): Int = when (c) {
            in '0'..'9' -> c - '0'
            in 'a'..'f' -> c - 'a' + 10
            in 'A'..'F' -> c - 'A' + 10
            else -> fail("invalid unicode escape")
        }

        private fun readNumber(): Any {
            val start = pos
            if (peek() == '-') pos++
            when (next()) {
                '0' -> Unit
                in '1'..'9' -> skipDigits()
                else -> fail("invalid number")
            }
            var fractional = false
            if (peek() == '.') {
                fractional = true
                pos++
                if (!skipDigits()) fail("invalid number")
            }
            if (peek() == 'e' || peek() == 'E') {
                fractional = true
                pos++
                if (peek() == '+' || peek() == '-') pos++
                if (!skipDigits()) fail("invalid number")
            }
            val token = text.substring(start, pos)
            return if (fractional) token.toDouble() else token.toLongOrNull() ?: token.toDouble()
        }

        /** Skips ASCII digits; returns whether at least one was skipped. */
        private fun skipDigits(): Boolean {
            val start = pos
            while (pos < text.length && text[pos] in '0'..'9') pos++
            return pos > start
        }

        private fun <T> readWord(word: String, value: T): T {
            if (!text.startsWith(word, pos)) fail("invalid literal")
            pos += word.length
            return value
        }

        private fun expect(c: Char) {
            if (next() != c) fail("expected '$c'")
        }

        private fun skipWhitespace() {
            while (pos < text.length) {
                val c = text[pos]
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') pos++ else break
            }
        }

        private fun peek(): Char? = if (pos < text.length) text[pos] else null

        private fun next(): Char {
            if (pos >= text.length) fail("unexpected end of input")
            return text[pos++]
        }

        private fun fail(reason: String): Nothing =
            throw IllegalArgumentException("Invalid JSON at offset $pos: $reason")
    }
}
