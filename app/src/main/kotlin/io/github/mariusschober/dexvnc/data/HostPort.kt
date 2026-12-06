package io.github.mariusschober.dexvnc.data

/** Outcome of [HostPort.parse]: a usable (host, port) pair or the reason it was rejected. */
sealed interface HostPortResult {
    data class Ok(val host: String, val port: Int) : HostPortResult
    data class Error(val error: HostPortError) : HostPortResult
}

enum class HostPortError {
    EMPTY_HOST,
    HAS_SPACES,
    INVALID_HOST,
    INVALID_IPV6,
    UNCLOSED_BRACKET,
    BAD_BRACKET_SUFFIX,
    MISSING_PORT,
    INVALID_PORT,
}

/**
 * Parses the "Server" field of the connection editor (pure Kotlin, no Android types).
 *
 * The input is trimmed and whitespace inside it is rejected. Accepted forms:
 * - `host`                             port 5900
 * - `host:N`                           N in 0..99 is a display number (port 5900 + N);
 *                                      N in 100..65535 is a port
 * - `host::N`                          literal port N (1..65535)
 * - `[ipv6]`, `[ipv6]:N`, `[ipv6]::N`  bracketed IPv6, same port rules
 * - `ipv6` without brackets            port 5900; the host is returned without brackets
 *
 * `host::N` always means a literal port. So an unbracketed address with one group before
 * `::` (for example `cafe::1`) reads as host `cafe`, port 1. Write such addresses in brackets.
 */
object HostPort {
    const val DEFAULT_PORT = 5900

    private const val DISPLAY_BASE_PORT = 5900
    private const val MAX_HOSTNAME_LENGTH = 253
    private const val MAX_LABEL_LENGTH = 63

    fun parse(input: String): HostPortResult {
        val text = input.trim()
        return when {
            text.isEmpty() -> fail(HostPortError.EMPTY_HOST)
            text.any { it.isWhitespace() } -> fail(HostPortError.HAS_SPACES)
            text.startsWith('[') -> parseBracketed(text)
            else -> parseBare(text)
        }
    }

    /**
     * Human-readable form with an explicit port, and IPv6 hosts bracketed. Ports 1..99 are
     * written as `host::N`, because `host:N` would read back as a display number. So
     * `parse(format(h, p))` always yields `(h, p)`.
     */
    fun format(host: String, port: Int): String {
        val address = if (host.contains(':')) "[$host]" else host
        return if (port in 1..99) "$address::$port" else "$address:$port"
    }

    private fun parseBracketed(text: String): HostPortResult {
        val close = text.indexOf(']')
        if (close < 0) return fail(HostPortError.UNCLOSED_BRACKET)
        val address = text.substring(1, close)
        if (address.isEmpty()) return fail(HostPortError.EMPTY_HOST)
        if (!isIpv6Literal(address)) return fail(HostPortError.INVALID_IPV6)
        val rest = text.substring(close + 1)
        return when {
            rest.isEmpty() -> ok(address, DEFAULT_PORT)
            rest.startsWith("::") -> literalPort(address, rest.substring(2))
            rest.startsWith(':') -> displayOrPort(address, rest.substring(1))
            else -> fail(HostPortError.BAD_BRACKET_SUFFIX)
        }
    }

    private fun parseBare(text: String): HostPortResult {
        val colons = text.count { it == ':' }
        return when {
            colons == 0 -> hostOnly(text)
            text.contains("::") -> parseDoubleColon(text)
            colons == 1 -> {
                val split = text.indexOf(':')
                val host = text.substring(0, split)
                val hostError = hostNameError(host)
                if (hostError != null) fail(hostError) else displayOrPort(host, text.substring(split + 1))
            }
            // Several colons and no "::": a full-length IPv6 address without brackets.
            else -> if (isIpv6Literal(text)) ok(text, DEFAULT_PORT) else fail(HostPortError.INVALID_IPV6)
        }
    }

    private fun hostOnly(host: String): HostPortResult {
        val hostError = hostNameError(host)
        return if (hostError != null) fail(hostError) else ok(host, DEFAULT_PORT)
    }

    private fun parseDoubleColon(text: String): HostPortResult {
        val split = text.indexOf("::")
        val before = text.substring(0, split)
        val after = text.substring(split + 2)
        // An IPv6 address: nothing or another colon before the "::", or no decimal port after it.
        if (before.isEmpty() || before.contains(':') || !after.isDecimal()) return bareIpv6(text)
        val hostError = hostNameError(before)
        return if (hostError != null) fail(hostError) else literalPort(before, after)
    }

    private fun bareIpv6(text: String): HostPortResult =
        if (isIpv6Literal(text)) ok(text, DEFAULT_PORT) else fail(HostPortError.INVALID_IPV6)

    /** Value after a single colon: 0..99 is a display number, 100..65535 a port. */
    private fun displayOrPort(host: String, value: String): HostPortResult {
        if (value.isEmpty()) return fail(HostPortError.MISSING_PORT)
        if (!value.isDecimal()) return fail(HostPortError.INVALID_PORT)
        val number = value.toIntOrNull() ?: return fail(HostPortError.INVALID_PORT)
        return when (number) {
            in 0..99 -> ok(host, DISPLAY_BASE_PORT + number)
            in 100..65535 -> ok(host, number)
            else -> fail(HostPortError.INVALID_PORT)
        }
    }

    /** Value after "::": always a literal port, 1..65535. */
    private fun literalPort(host: String, value: String): HostPortResult {
        if (value.isEmpty()) return fail(HostPortError.MISSING_PORT)
        if (!value.isDecimal()) return fail(HostPortError.INVALID_PORT)
        val port = value.toIntOrNull() ?: return fail(HostPortError.INVALID_PORT)
        return if (port in 1..65535) ok(host, port) else fail(HostPortError.INVALID_PORT)
    }

    /** Null when [host] is a usable host name or IPv4 address. */
    private fun hostNameError(host: String): HostPortError? {
        if (host.isEmpty()) return HostPortError.EMPTY_HOST
        val name = host.removeSuffix(".")
        if (name.isEmpty() || name.length > MAX_HOSTNAME_LENGTH) return HostPortError.INVALID_HOST
        if (!name.all { it.isHostChar() }) return HostPortError.INVALID_HOST
        if (name.all { it in '0'..'9' || it == '.' }) {
            return if (isIpv4(name)) null else HostPortError.INVALID_HOST
        }
        val labelsOk = name.split('.').all { label ->
            label.isNotEmpty() &&
                label.length <= MAX_LABEL_LENGTH &&
                !label.startsWith('-') &&
                !label.endsWith('-')
        }
        return if (labelsOk) null else HostPortError.INVALID_HOST
    }

    private fun isIpv4(text: String): Boolean {
        val parts = text.split('.')
        return parts.size == 4 && parts.all { part ->
            part.isDecimal() && part.length <= 3 && part.toInt() <= 255
        }
    }

    /**
     * RFC 4291 text form: eight 16-bit groups, or fewer with one "::". The last group may be a
     * dotted IPv4 address (two groups). An optional "%zone" suffix is allowed.
     */
    private fun isIpv6Literal(text: String): Boolean {
        val zone = text.indexOf('%')
        val address = if (zone >= 0) text.substring(0, zone) else text
        if (zone >= 0 && !text.substring(zone + 1).let { z -> z.isNotEmpty() && z.all { it.isHostChar() } }) {
            return false
        }
        val doubleColon = address.indexOf("::")
        if (doubleColon >= 0 && address.indexOf("::", doubleColon + 1) >= 0) return false
        val head = if (doubleColon >= 0) address.substring(0, doubleColon) else address
        val tail = if (doubleColon >= 0) address.substring(doubleColon + 2) else ""
        val groups = (if (head.isEmpty()) emptyList() else head.split(':')) +
            (if (tail.isEmpty()) emptyList() else tail.split(':'))
        var weight = 0
        for ((index, group) in groups.withIndex()) {
            if (group.isEmpty()) return false
            if (group.contains('.')) {
                val isFinal = index == groups.lastIndex && (doubleColon < 0 || tail.isNotEmpty())
                if (!isFinal || !isIpv4(group)) return false
                weight += 2
            } else {
                if (group.length > 4 || !group.all { isHexDigit(it) }) return false
                weight += 1
            }
        }
        return if (doubleColon >= 0) weight <= 7 else weight == 8
    }

    private fun isHexDigit(c: Char): Boolean = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

    private fun Char.isHostChar(): Boolean =
        this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9' || this == '-' || this == '.' || this == '_'

    private fun String.isDecimal(): Boolean = isNotEmpty() && all { it in '0'..'9' }

    private fun ok(host: String, port: Int): HostPortResult = HostPortResult.Ok(host, port)

    private fun fail(error: HostPortError): HostPortResult = HostPortResult.Error(error)
}
