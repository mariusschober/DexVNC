package io.github.mariusschober.dexvnc.data

import io.github.mariusschober.dexvnc.data.HostPortError.BAD_BRACKET_SUFFIX
import io.github.mariusschober.dexvnc.data.HostPortError.EMPTY_HOST
import io.github.mariusschober.dexvnc.data.HostPortError.HAS_SPACES
import io.github.mariusschober.dexvnc.data.HostPortError.INVALID_HOST
import io.github.mariusschober.dexvnc.data.HostPortError.INVALID_IPV6
import io.github.mariusschober.dexvnc.data.HostPortError.INVALID_PORT
import io.github.mariusschober.dexvnc.data.HostPortError.MISSING_PORT
import io.github.mariusschober.dexvnc.data.HostPortError.UNCLOSED_BRACKET
import org.junit.Assert.assertEquals
import org.junit.Test

class HostPortTest {

    private fun assertOk(input: String, host: String, port: Int) {
        assertEquals("parse(\"$input\")", HostPortResult.Ok(host, port), HostPort.parse(input))
    }

    private fun assertError(input: String, error: HostPortError) {
        assertEquals("parse(\"$input\")", HostPortResult.Error(error), HostPort.parse(input))
    }

    // Host only: default VNC port 5900.

    @Test
    fun hostNameUsesDefaultPort() {
        assertOk("vps.example.com", "vps.example.com", 5900)
        assertOk("localhost", "localhost", 5900)
        assertOk("host_name", "host_name", 5900)
    }

    @Test
    fun ipv4UsesDefaultPort() {
        assertOk("192.0.2.10", "192.0.2.10", 5900)
    }

    @Test
    fun trailingDotIsAllowed() {
        assertOk("vps.example.com.", "vps.example.com.", 5900)
    }

    // Single colon: display numbers 0..99, ports from 100.

    @Test
    fun displayNumberOneIsPort5901() {
        assertOk("vps.example.com:1", "vps.example.com", 5901)
    }

    @Test
    fun displayNumberZeroIsPort5900() {
        assertOk("host:0", "host", 5900)
        assertOk("host:00", "host", 5900)
    }

    @Test
    fun displayNumberNinetyNineIsPort5999() {
        assertOk("host:99", "host", 5999)
    }

    @Test
    fun valuesFromOneHundredAreLiteralPorts() {
        assertOk("host:100", "host", 100)
        assertOk("host:5901", "host", 5901)
        assertOk("host:65535", "host", 65535)
    }

    @Test
    fun leadingZerosInPortAreAccepted() {
        assertOk("host:05901", "host", 5901)
    }

    @Test
    fun portAboveRangeIsRejected() {
        assertError("host:65536", INVALID_PORT)
        assertError("host:70000", INVALID_PORT)
        assertError("host:99999999999999999999", INVALID_PORT)
    }

    @Test
    fun nonNumericPortIsRejected() {
        assertError("host:abc", INVALID_PORT)
        assertError("host:-1", INVALID_PORT)
        assertError("host:+5901", INVALID_PORT)
        assertError("host:59o1", INVALID_PORT)
    }

    @Test
    fun missingPortAfterColonIsRejected() {
        assertError("host:", MISSING_PORT)
    }

    // Double colon: always a literal port.

    @Test
    fun doubleColonIsLiteralPort() {
        assertOk("host::5901", "host", 5901)
        assertOk("host::1", "host", 1)
        assertOk("192.0.2.1::5901", "192.0.2.1", 5901)
    }

    @Test
    fun literalPortZeroAndOverflowAreRejected() {
        assertError("host::0", INVALID_PORT)
        assertError("host::65536", INVALID_PORT)
    }

    @Test
    fun literalPortMissingIsRejected() {
        assertError("[2001:db8::1]::", MISSING_PORT)
    }

    @Test
    fun documentedAmbiguityFollowsHostPortRule() {
        // Unbracketed "cafe::1" reads as host:port, so the port is 1. Brackets are required for IPv6.
        assertOk("cafe::1", "cafe", 1)
    }

    // Bracketed IPv6.

    @Test
    fun bracketedIpv6WithoutPortUsesDefaultPort() {
        assertOk("[2001:db8::1]", "2001:db8::1", 5900)
    }

    @Test
    fun bracketedIpv6WithPortOrDisplayNumber() {
        assertOk("[2001:db8::1]:5901", "2001:db8::1", 5901)
        assertOk("[2001:db8::1]:1", "2001:db8::1", 5901)
        assertOk("[2001:db8::1]::5901", "2001:db8::1", 5901)
    }

    @Test
    fun bracketedIpv6WithZoneAndEmbeddedIpv4() {
        assertOk("[fe80::1%eth0]:5901", "fe80::1%eth0", 5901)
        assertOk("[::ffff:192.0.2.1]", "::ffff:192.0.2.1", 5900)
    }

    @Test
    fun bracketedIpv6Errors() {
        assertError("[2001:db8::1", UNCLOSED_BRACKET)
        assertError("[2001:db8::1]x", BAD_BRACKET_SUFFIX)
        assertError("[]", EMPTY_HOST)
        assertError("[example.com]", INVALID_IPV6)
        assertError("[2001:db8::g]", INVALID_IPV6)
        assertError("[1:2:3]", INVALID_IPV6)
        assertError("[1::2::3]", INVALID_IPV6)
        assertError("[:::]", INVALID_IPV6)
        assertError("[12345::1]", INVALID_IPV6)
        assertError("[1:2:3:4:5:6:7:8:9]", INVALID_IPV6)
        assertError("[1.2.3.4]", INVALID_IPV6)
        assertError("[::ffff:192.0.2.256]", INVALID_IPV6)
        assertError("[fe80::1%]", INVALID_IPV6)
        assertError("[fe80::1]:99999", INVALID_PORT)
    }

    // Bare IPv6 (no brackets): host is returned as typed, port 5900.

    @Test
    fun bareIpv6IsHostWithDefaultPort() {
        assertOk("2001:db8:1::1", "2001:db8:1::1", 5900)
        assertOk("2001:db8:0:0:0:0:0:1", "2001:db8:0:0:0:0:0:1", 5900)
        assertOk("::1", "::1", 5900)
        assertOk("::", "::", 5900)
        assertOk("fe80::", "fe80::", 5900)
        assertOk("1:2:3:4:5:6:7::", "1:2:3:4:5:6:7::", 5900)
    }

    @Test
    fun bareIpv6ErrorsAreRejected() {
        assertError("1:2:3:4:5:6:7:8:9", INVALID_IPV6)
        assertError("1:2:3:4:5:6:7:8::", INVALID_IPV6)
        assertError("a:b:c", INVALID_IPV6)
        assertError("1.2.3.4::", INVALID_IPV6)
        assertError("host::", INVALID_IPV6)
    }

    // Whitespace and empties.

    @Test
    fun surroundingWhitespaceIsTrimmed() {
        assertOk("  vps.example.com:1 \t", "vps.example.com", 5901)
        assertOk("host\n", "host", 5900)
    }

    @Test
    fun whitespaceInsideIsRejected() {
        assertError("vps example.com", HAS_SPACES)
        assertError("host: 5901", HAS_SPACES)
        assertError("[2001:db8::1] :5901", HAS_SPACES)
    }

    @Test
    fun emptyInputIsRejected() {
        assertError("", EMPTY_HOST)
        assertError("   ", EMPTY_HOST)
    }

    @Test
    fun missingHostIsRejected() {
        assertError(":5901", EMPTY_HOST)
        assertError(":", EMPTY_HOST)
    }

    // Host name rules.

    @Test
    fun invalidHostCharactersAreRejected() {
        assertError("host/name", INVALID_HOST)
        assertError("héllo", INVALID_HOST)
        assertError("host!", INVALID_HOST)
        assertError("]", INVALID_HOST)
    }

    @Test
    fun schemePrefixFailsOnThePort() {
        assertError("vnc://host", INVALID_PORT)
    }

    @Test
    fun hyphenAtLabelEdgeIsRejected() {
        assertError("-bad.example.com", INVALID_HOST)
        assertError("bad-.example.com", INVALID_HOST)
    }

    @Test
    fun emptyLabelIsRejected() {
        assertError("host..example", INVALID_HOST)
        assertError(".", INVALID_HOST)
    }

    @Test
    fun labelLengthLimitIsSixtyThree() {
        assertOk("a".repeat(63), "a".repeat(63), 5900)
        assertError("a".repeat(64), INVALID_HOST)
    }

    @Test
    fun hostNameLengthLimitIs253() {
        val label = "a".repeat(63)
        val at253 = listOf(label, label, label, "a".repeat(61)).joinToString(".")
        assertEquals(253, at253.length)
        assertOk(at253, at253, 5900)
        assertError("$at253.a", INVALID_HOST)
    }

    @Test
    fun dottedNumbersMustBeValidIpv4() {
        assertError("192.0.2.300", INVALID_HOST)
        assertError("1234", INVALID_HOST)
        assertOk("10.0.0.1:5901", "10.0.0.1", 5901)
    }

    // Formatting.

    @Test
    fun formatShowsLiteralPort() {
        assertEquals("vps.example.com:5901", HostPort.format("vps.example.com", 5901))
        assertEquals("192.0.2.10:5900", HostPort.format("192.0.2.10", 5900))
    }

    @Test
    fun formatUsesDoubleColonBelowOneHundred() {
        // "host:1" would read back as display 1 (port 5901), so the literal form is used.
        assertEquals("192.0.2.10::1", HostPort.format("192.0.2.10", 1))
        assertEquals("[2001:db8::1]::99", HostPort.format("2001:db8::1", 99))
    }

    @Test
    fun formatBracketsIpv6Hosts() {
        assertEquals("[2001:db8::1]:5900", HostPort.format("2001:db8::1", 5900))
        assertEquals("[fe80::1%eth0]:5901", HostPort.format("fe80::1%eth0", 5901))
    }

    @Test
    fun formatThenParseRoundTrips() {
        val samples = listOf(
            "vps.example.com" to 5900,
            "vps.example.com" to 5901,
            "192.0.2.10" to 1,
            "vps.example.com." to 65535,
            "2001:db8::1" to 5900,
            "fe80::1%eth0" to 5901,
            "2001:db8::42" to 1234,
        )
        for ((host, port) in samples) {
            val text = HostPort.format(host, port)
            assertOk(text, host, port)
        }
    }
}
