package io.github.mariusschober.dexvnc.data

import io.github.mariusschober.dexvnc.data.SshServerError.BAD_BRACKET_SUFFIX
import io.github.mariusschober.dexvnc.data.SshServerError.EMPTY_HOST
import io.github.mariusschober.dexvnc.data.SshServerError.HAS_SPACES
import io.github.mariusschober.dexvnc.data.SshServerError.INVALID_HOST
import io.github.mariusschober.dexvnc.data.SshServerError.INVALID_IPV6
import io.github.mariusschober.dexvnc.data.SshServerError.INVALID_PORT
import io.github.mariusschober.dexvnc.data.SshServerError.MISSING_PORT
import io.github.mariusschober.dexvnc.data.SshServerError.UNCLOSED_BRACKET
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SshEndpointTest {

    private fun assertOk(input: String, host: String, port: Int) {
        assertEquals("parseServer(\"$input\")", SshServerResult.Ok(host, port), SshEndpoint.parseServer(input))
    }

    private fun assertError(input: String, error: SshServerError) {
        assertEquals("parseServer(\"$input\")", SshServerResult.Error(error), SshEndpoint.parseServer(input))
    }

    // Host only: port 22.

    @Test
    fun hostOnlyUsesPort22() {
        assertOk("ssh.example.test", "ssh.example.test", 22)
        assertOk("192.0.2.10", "192.0.2.10", 22)
    }

    // Single colon: always a literal port. HostPort would read 1 and 22 as display numbers.

    @Test
    fun portAfterColonIsLiteral() {
        assertOk("ssh.example.test:2222", "ssh.example.test", 2222)
        assertOk("ssh.example.test:1", "ssh.example.test", 1)
        assertOk("ssh.example.test:22", "ssh.example.test", 22)
        assertOk("ssh.example.test:99", "ssh.example.test", 99)
        assertOk("ssh.example.test:65535", "ssh.example.test", 65535)
        assertOk("ssh.example.test:0022", "ssh.example.test", 22)
        assertOk("192.0.2.10:2222", "192.0.2.10", 2222)
    }

    @Test
    fun portErrors() {
        assertError("ssh.example.test:", MISSING_PORT)
        assertError("ssh.example.test:0", INVALID_PORT)
        assertError("ssh.example.test:65536", INVALID_PORT)
        assertError("ssh.example.test:abc", INVALID_PORT)
        assertError("ssh.example.test:-22", INVALID_PORT)
        assertError("ssh.example.test:+22", INVALID_PORT)
        assertError("ssh.example.test:99999999999999999999", INVALID_PORT)
    }

    @Test
    fun surroundingWhitespaceIsTrimmed() {
        assertOk("  ssh.example.test:2222 \t", "ssh.example.test", 2222)
    }

    @Test
    fun whitespaceInsideAndEmptyInputAreRejected() {
        assertError("ssh example.test", HAS_SPACES)
        assertError("ssh.example.test: 2222", HAS_SPACES)
        assertError("", EMPTY_HOST)
        assertError("   ", EMPTY_HOST)
    }

    @Test
    fun hostErrors() {
        assertError(":2222", EMPTY_HOST)
        assertError(":", EMPTY_HOST)
        assertError("host/name", INVALID_HOST)
        assertError("héllo", INVALID_HOST)
        assertError("-bad.example.test", INVALID_HOST)
        assertError("host..example", INVALID_HOST)
        assertError("192.0.2.300", INVALID_HOST)
        assertError("1234", INVALID_HOST)
    }

    // Brackets: IPv6 with or without a port.

    @Test
    fun bracketedIpv6WithOptionalPort() {
        assertOk("[2001:db8::1]", "2001:db8::1", 22)
        assertOk("[2001:db8::1]:22", "2001:db8::1", 22)
        assertOk("[2001:db8::1]:2222", "2001:db8::1", 2222)
        assertOk("[fe80::1%eth0]:2222", "fe80::1%eth0", 2222)
    }

    @Test
    fun bracketErrors() {
        assertError("[2001:db8::1", UNCLOSED_BRACKET)
        assertError("[2001:db8::1]x", BAD_BRACKET_SUFFIX)
        assertError("[2001:db8::1]::2222", BAD_BRACKET_SUFFIX)
        assertError("[2001:db8::1]:", MISSING_PORT)
        assertError("[2001:db8::1]:70000", INVALID_PORT)
        assertError("[]", EMPTY_HOST)
        assertError("[example.test]", INVALID_IPV6)
        assertError("[2001:db8::g]", INVALID_IPV6)
    }

    // Bare IPv6: no brackets, so no port.

    @Test
    fun bareIpv6HasPort22() {
        assertOk("2001:db8::1", "2001:db8::1", 22)
        assertOk("::1", "::1", 22)
        assertError("1:2:3:4:5:6:7:8:9", INVALID_IPV6)
    }

    @Test
    fun doubleColonAfterHostIsNotALiteralPort() {
        // HostPort reads "host::N" as a port. For SSH that form is refused, so the port is never guessed.
        assertError("ssh.example.test::2222", INVALID_IPV6)
    }

    // Formatting.

    @Test
    fun formatOmitsPort22AndBracketsIpv6() {
        assertEquals("ssh.example.test", SshEndpoint.formatServer("ssh.example.test", 22))
        assertEquals("ssh.example.test:2222", SshEndpoint.formatServer("ssh.example.test", 2222))
        // Written as a literal port, so it parses back to port 2 and not display port 5902.
        assertEquals("ssh.example.test:2", SshEndpoint.formatServer("ssh.example.test", 2))
        assertEquals("[2001:db8::1]", SshEndpoint.formatServer("2001:db8::1", 22))
        assertEquals("[2001:db8::1]:2222", SshEndpoint.formatServer("2001:db8::1", 2222))
    }

    @Test
    fun formatThenParseRoundTrips() {
        val samples = listOf(
            "ssh.example.test" to 22,
            "ssh.example.test" to 2,
            "192.0.2.10" to 65535,
            "2001:db8::1" to 22,
            "fe80::1%eth0" to 2222,
        )
        for ((host, port) in samples) {
            assertOk(SshEndpoint.formatServer(host, port), host, port)
        }
    }

    // Login name.

    @Test
    fun validUsersAreAccepted() {
        assertNull(SshEndpoint.checkUser("alice"))
        assertNull(SshEndpoint.checkUser("alice.smith-01_x"))
    }

    @Test
    fun invalidUsersAreRejected() {
        assertEquals(SshUserError.EMPTY, SshEndpoint.checkUser(""))
        assertEquals(SshUserError.INVALID, SshEndpoint.checkUser("al ice"))
        assertEquals(SshUserError.INVALID, SshEndpoint.checkUser("ali\tce"))
        assertEquals(SshUserError.INVALID, SshEndpoint.checkUser("alice@ssh.example.test"))
        assertEquals(SshUserError.INVALID, SshEndpoint.checkUser("alice:22"))
    }
}
