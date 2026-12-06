package io.github.mariusschober.dexvnc.ssh

import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SshWireTest {

    // A throwaway key made with `ssh-keygen -t ecdsa -b 256` for this test (private half
    // discarded). The expected line and fingerprint are OpenSSH's own output.
    private val x = BigInteger("b6f82d6159d67b0704d33eecd592076e11b34f7c636b340d8af4922faa02c56b", 16)
    private val y = BigInteger("0d65d5c6b75b33c64c2b484e65b10a6b531e1f9e324bc087bf59371b5f7a9485", 16)
    private val opensshBase64 =
        "AAAAE2VjZHNhLXNoYTItbmlzdHAyNTYAAAAIbmlzdHAyNTYAAABBBLb4LWFZ1nsHBNM+7NWSB24Rs098Y2s0DYr0ki+qAsVrDWXVxrdbM8ZMK0hOZbEKa1MeH54yS8CHv1k3G196lIU="
    private val opensshFingerprint = "SHA256:8ryMaACRdxZFFuFlUIvZLPx4NL3i9jd+zcM8HmARWNM"

    @Test
    fun publicBlobMatchesOpenSsh() {
        val blob = SshWire.ecdsaP256PublicBlob(x, y)
        assertEquals(opensshBase64, Base64.getEncoder().encodeToString(blob))
        assertEquals("ecdsa-sha2-nistp256 $opensshBase64 test@dexvnc", SshWire.openSshLine(blob, "test@dexvnc"))
    }

    @Test
    fun fingerprintMatchesSshKeygen() {
        assertEquals(opensshFingerprint, SshWire.fingerprint(SshWire.ecdsaP256PublicBlob(x, y)))
    }

    @Test
    fun coordinateIsLeftPadded() {
        // y starts with 0x0d: BigInteger drops nothing, but a small value must be padded.
        assertArrayEquals(ByteArray(31) + byteArrayOf(5), SshWire.coordinate(BigInteger.valueOf(5)))
        // Top bit set: BigInteger.toByteArray() adds a sign byte that must not survive.
        assertEquals(32, SshWire.coordinate(x).size)
    }

    @Test
    fun mpintRules() {
        assertArrayEquals(ByteArray(0), SshWire.mpintBody(byteArrayOf(0, 0)))
        assertArrayEquals(byteArrayOf(0x7f), SshWire.mpintBody(byteArrayOf(0, 0x7f)))
        assertArrayEquals(byteArrayOf(0, 0x80.toByte()), SshWire.mpintBody(byteArrayOf(0x80.toByte())))
        assertArrayEquals(byteArrayOf(0, 0x80.toByte(), 1), SshWire.mpintBody(byteArrayOf(0, 0, 0x80.toByte(), 1)))
    }

    @Test
    fun stringIsLengthPrefixed() {
        assertArrayEquals(byteArrayOf(0, 0, 0, 2, 'a'.code.toByte(), 'b'.code.toByte()), SshWire.string("ab"))
    }

    /** Sign with the JCA (as the Keystore does), convert, parse back and verify. */
    @Test
    fun derSignatureRoundTrips() {
        val kpg = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
        repeat(32) { i ->
            val kp = kpg.generateKeyPair()
            val data = "session-id-and-userauth-request-$i".toByteArray()
            val der = Signature.getInstance("SHA256withECDSA").run {
                initSign(kp.private); update(data); sign()
            }
            val blob = SshWire.ecdsaSignatureFromDer(der)

            val buf = ByteBuffer.wrap(blob)
            assertEquals("ecdsa-sha2-nistp256", String(readString(buf), Charsets.US_ASCII))
            val inner = ByteBuffer.wrap(readString(buf))
            assertTrue("no trailing bytes", !buf.hasRemaining())
            val r = readString(inner)
            val s = readString(inner)
            assertTrue(!inner.hasRemaining())
            for (m in listOf(r, s)) {
                // Valid mpint: positive and minimal.
                assertTrue(m.isNotEmpty() && m[0].toInt() and 0x80 == 0)
                assertTrue(m.size == 1 || m[0].toInt() != 0 || m[1].toInt() and 0x80 != 0)
            }

            val reDer = derSequence(r, s)
            val ok = Signature.getInstance("SHA256withECDSA").run {
                initVerify(kp.public); update(data); verify(reDer)
            }
            assertTrue("signature $i verifies", ok)

            // The public blob of a JCA key round-trips through the same helpers.
            val pub = kp.public as ECPublicKey
            assertEquals(4 + 19 + 4 + 8 + 4 + 65, SshWire.ecdsaP256PublicBlob(pub.w.affineX, pub.w.affineY).size)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTrailingBytes() {
        SshWire.ecdsaSignatureFromDer(byteArrayOf(0x30, 6, 2, 1, 1, 2, 1, 1, 0))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNegativeInteger() {
        SshWire.ecdsaSignatureFromDer(byteArrayOf(0x30, 6, 2, 1, 0x81.toByte(), 2, 1, 1))
    }

    private fun readString(buf: ByteBuffer): ByteArray {
        val n = buf.int
        return ByteArray(n).also { buf.get(it) }
    }

    /** DER SEQUENCE of two INTEGERs whose contents are already minimal mpint bodies. */
    private fun derSequence(r: ByteArray, s: ByteArray): ByteArray {
        val body = byteArrayOf(2, r.size.toByte()) + r + byteArrayOf(2, s.size.toByte()) + s
        return byteArrayOf(0x30, body.size.toByte()) + body
    }
}
