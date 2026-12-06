package io.github.mariusschober.dexvnc.data

/** Outcome of [SshEndpoint.parseServer]: the SSH host and port, or the reason it was rejected. */
sealed interface SshServerResult {
    data class Ok(val host: String, val port: Int) : SshServerResult
    data class Error(val error: SshServerError) : SshServerResult
}

enum class SshServerError {
    EMPTY_HOST,
    HAS_SPACES,
    INVALID_HOST,
    INVALID_IPV6,
    UNCLOSED_BRACKET,
    BAD_BRACKET_SUFFIX,
    MISSING_PORT,
    INVALID_PORT,
}

enum class SshUserError {
    EMPTY,
    INVALID,
}

/**
 * The SSH server and login of a tunnel (the "SSH server" and "SSH user" fields of the editor).
 * Pure Kotlin, unit-tested on the JVM.
 *
 * The server field takes `host`, `host:port`, `[ipv6]` or `[ipv6]:port`. The port defaults to
 * 22 and is always a literal port. [HostPort] checks only the host part: its single-colon rule
 * reads 0..99 as display numbers, so `host:22` through it would mean port 5922. Returned hosts
 * have no brackets.
 */
object SshEndpoint {
    const val DEFAULT_PORT = 22

    private const val MAX_PORT = 65535

    fun parseServer(input: String): SshServerResult {
        val text = input.trim()
        return when {
            text.isEmpty() -> fail(SshServerError.EMPTY_HOST)
            text.any { it.isWhitespace() } -> fail(SshServerError.HAS_SPACES)
            text.startsWith('[') -> parseBracketed(text)
            else -> parseBare(text)
        }
    }

    /** Inverse of [parseServer]: `host`, or `host:port` when the port is not 22. IPv6 hosts get brackets. */
    fun formatServer(host: String, port: Int): String {
        val address = if (host.contains(':')) "[$host]" else host
        return if (port == DEFAULT_PORT) address else "$address:$port"
    }

    /** Null when [user] is usable as an SSH login name. Callers pass the trimmed text. */
    fun checkUser(user: String): SshUserError? = when {
        user.isEmpty() -> SshUserError.EMPTY
        user.any { it.isWhitespace() || it == '@' || it == ':' } -> SshUserError.INVALID
        else -> null
    }

    private fun parseBracketed(text: String): SshServerResult {
        val close = text.indexOf(']')
        if (close < 0) return fail(SshServerError.UNCLOSED_BRACKET)
        val address = text.substring(1, close)
        if (address.isEmpty()) return fail(SshServerError.EMPTY_HOST)
        val host = ipv6(address) ?: return fail(SshServerError.INVALID_IPV6)
        val rest = text.substring(close + 1)
        return when {
            rest.isEmpty() -> ok(host, DEFAULT_PORT)
            rest == ":" -> fail(SshServerError.MISSING_PORT)
            // "::port" is the HostPort spelling; it is not accepted here, so it counts as a bad suffix.
            rest.startsWith(':') && !rest.startsWith("::") -> literalPort(rest.substring(1))?.let { ok(host, it) }
                ?: fail(SshServerError.INVALID_PORT)
            else -> fail(SshServerError.BAD_BRACKET_SUFFIX)
        }
    }

    private fun parseBare(text: String): SshServerResult {
        val colons = text.count { it == ':' }
        return when {
            colons == 0 -> hostName(text)?.let { ok(it, DEFAULT_PORT) } ?: nameError(text)
            colons == 1 -> {
                val split = text.indexOf(':')
                val host = text.substring(0, split)
                val port = text.substring(split + 1)
                when {
                    hostName(host) == null -> nameError(host)
                    port.isEmpty() -> fail(SshServerError.MISSING_PORT)
                    else -> literalPort(port)?.let { ok(host, it) } ?: fail(SshServerError.INVALID_PORT)
                }
            }
            // Several colons without brackets can only be an IPv6 address, which has no port.
            else -> ipv6(text)?.let { ok(it, DEFAULT_PORT) } ?: fail(SshServerError.INVALID_IPV6)
        }
    }

    /** The host as [HostPort] returns it for a bare host name or IPv4 address; null when refused. */
    private fun hostName(host: String): String? = (HostPort.parse(host) as? HostPortResult.Ok)?.host

    /** Reason a host name was refused: an empty host, or a name with characters or labels that are not allowed. */
    private fun nameError(host: String): SshServerResult =
        fail(if (host.isEmpty()) SshServerError.EMPTY_HOST else SshServerError.INVALID_HOST)

    /** An IPv6 address without brackets, checked through [HostPort]'s bracketed form. Null when invalid. */
    private fun ipv6(address: String): String? = (HostPort.parse("[$address]") as? HostPortResult.Ok)?.host

    private fun literalPort(value: String): Int? =
        if (value.isNotEmpty() && value.all { it in '0'..'9' }) {
            value.toIntOrNull()?.takeIf { it in 1..MAX_PORT }
        } else {
            null
        }

    private fun ok(host: String, port: Int): SshServerResult = SshServerResult.Ok(host, port)

    private fun fail(error: SshServerError): SshServerResult = SshServerResult.Error(error)
}
