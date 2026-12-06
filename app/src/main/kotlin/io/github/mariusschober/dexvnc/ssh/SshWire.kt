package io.github.mariusschober.dexvnc.ssh

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.MessageDigest
import java.util.Base64

/**
 * SSH wire encoding (RFC 4251 §5, RFC 5656) for the phone's ECDSA P-256 key, whose private
 * half never leaves the Android Keystore. Pure functions, unit-tested on the JVM.
 */
object SshWire {
    const val ECDSA_P256 = "ecdsa-sha2-nistp256"
    private const val CURVE_P256 = "nistp256"
    private const val COORD_BYTES = 32

    /** uint32 length + bytes. */
    fun string(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(4 + bytes.size)
        val n = bytes.size
        out.write(n ushr 24 and 0xff)
        out.write(n ushr 16 and 0xff)
        out.write(n ushr 8 and 0xff)
        out.write(n and 0xff)
        out.write(bytes)
        return out.toByteArray()
    }

    fun string(text: String): ByteArray = string(text.toByteArray(Charsets.US_ASCII))

    /**
     * The mpint body for a non-negative number given as big-endian magnitude bytes: no
     * superfluous leading zeros, one 0x00 when the top bit is set, empty for zero.
     */
    fun mpintBody(magnitude: ByteArray): ByteArray {
        var i = 0
        while (i < magnitude.size && magnitude[i].toInt() == 0) i++
        if (i == magnitude.size) return ByteArray(0)
        val trimmed = magnitude.copyOfRange(i, magnitude.size)
        return if (trimmed[0].toInt() and 0x80 != 0) byteArrayOf(0) + trimmed else trimmed
    }

    /** Unsigned big-endian, left-padded to [COORD_BYTES]. */
    fun coordinate(value: BigInteger): ByteArray {
        require(value.signum() >= 0) { "negative coordinate" }
        val raw = value.toByteArray().let { if (it.size > 1 && it[0].toInt() == 0) it.copyOfRange(1, it.size) else it }
        require(raw.size <= COORD_BYTES) { "coordinate too large" }
        return ByteArray(COORD_BYTES - raw.size) + raw
    }

    /** RFC 5656 §3.1 public key blob: string(alg) string("nistp256") string(0x04 || X || Y). */
    fun ecdsaP256PublicBlob(x: BigInteger, y: BigInteger): ByteArray {
        val point = byteArrayOf(0x04) + coordinate(x) + coordinate(y)
        return string(ECDSA_P256) + string(CURVE_P256) + string(point)
    }

    /**
     * Converts a JCA ECDSA signature (DER SEQUENCE { INTEGER r, INTEGER s }) into the SSH
     * signature blob: string(alg) string(mpint r || mpint s) (RFC 5656 §3.1.2).
     */
    fun ecdsaSignatureFromDer(der: ByteArray): ByteArray {
        val reader = DerReader(der)
        reader.expectTag(0x30)
        val seqEnd = reader.readLength().let { reader.pos + it }
        require(seqEnd == der.size) { "trailing bytes after signature" }
        val r = reader.readInteger()
        val s = reader.readInteger()
        require(reader.pos == seqEnd) { "unexpected data in signature" }
        val inner = string(mpintBody(r)) + string(mpintBody(s))
        return string(ECDSA_P256) + string(inner)
    }

    /** OpenSSH fingerprint: "SHA256:" + unpadded base64 of the SHA-256 of the key blob. */
    fun fingerprint(blob: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(blob)
        return "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(digest)
    }

    /** One authorized_keys line. [comment] must not contain whitespace-sensitive secrets. */
    fun openSshLine(blob: ByteArray, comment: String): String =
        "$ECDSA_P256 ${Base64.getEncoder().encodeToString(blob)} $comment"

    private class DerReader(private val data: ByteArray) {
        var pos = 0

        fun expectTag(tag: Int) {
            require(pos < data.size && data[pos].toInt() and 0xff == tag) { "unexpected DER tag" }
            pos++
        }

        fun readLength(): Int {
            require(pos < data.size) { "truncated DER" }
            val first = data[pos++].toInt() and 0xff
            if (first < 0x80) return first
            val count = first and 0x7f
            require(count in 1..2 && pos + count <= data.size) { "bad DER length" }
            var len = 0
            repeat(count) { len = len shl 8 or (data[pos++].toInt() and 0xff) }
            return len
        }

        fun readInteger(): ByteArray {
            expectTag(0x02)
            val len = readLength()
            require(len in 1..(data.size - pos)) { "bad DER integer" }
            val value = data.copyOfRange(pos, pos + len)
            pos += len
            require(value[0].toInt() and 0x80 == 0) { "negative DER integer" }
            return value
        }
    }
}
