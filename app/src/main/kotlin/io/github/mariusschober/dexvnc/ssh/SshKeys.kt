package io.github.mariusschober.dexvnc.ssh

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.util.Log
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec

/**
 * The phone's SSH identity: one ECDSA P-256 key created in the Android Keystore. The private
 * key is generated inside the secure hardware and cannot be exported, so a copy of the app's
 * data is useless to an attacker; the server side should still restrict it (see
 * docs/ENVIRONMENT.md: `restrict,port-forwarding,permitopen=...`).
 *
 * No user authentication is required to sign: shortcuts and auto-reconnect must work without
 * a prompt, also while the phone is locked.
 */
object SshKeys {
    private const val TAG = "DexVNC/SshKey"
    private const val ALIAS = "dexvnc_ssh_p256"
    private const val PROVIDER = "AndroidKeyStore"

    data class Info(
        /** One authorized_keys line: "ecdsa-sha2-nistp256 AAAA… dexvnc@<model>". */
        val publicKeyLine: String,
        /** "SHA256:…", as `ssh-keygen -lf` prints it. */
        val fingerprint: String,
        /** "StrongBox", "TEE" or "software". */
        val storage: String,
    )

    /** The key's public half; creates the key on first use. Blocking (Keystore I/O): call off the main thread when possible. */
    @Synchronized
    fun info(): Info {
        val (pub, priv) = keyPair()
        val blob = SshWire.ecdsaP256PublicBlob(pub.w.affineX, pub.w.affineY)
        return Info(SshWire.openSshLine(blob, comment()), SshWire.fingerprint(blob), storage(priv))
    }

    /** Replaces the key. Servers that trusted the old key must be given the new line. */
    @Synchronized
    fun regenerate(): Info {
        keyStore().deleteEntry(ALIAS)
        Log.i(TAG, "SSH key deleted; creating a new one")
        return info()
    }

    /** RFC 5656 public key blob of the current key. */
    @Synchronized
    internal fun publicBlob(): ByteArray {
        val (pub, _) = keyPair()
        return SshWire.ecdsaP256PublicBlob(pub.w.affineX, pub.w.affineY)
    }

    /** Signs [data] inside the Keystore and returns the SSH signature blob. */
    @Synchronized
    internal fun sign(data: ByteArray): ByteArray {
        val (_, priv) = keyPair()
        val der = Signature.getInstance("SHA256withECDSA").run {
            initSign(priv)
            update(data)
            sign()
        }
        return SshWire.ecdsaSignatureFromDer(der)
    }

    private fun keyPair(): Pair<ECPublicKey, PrivateKey> {
        val ks = keyStore()
        val entry = ks.getEntry(ALIAS, null) as? KeyStore.PrivateKeyEntry ?: run {
            generate()
            ks.getEntry(ALIAS, null) as KeyStore.PrivateKeyEntry
        }
        return (entry.certificate.publicKey as ECPublicKey) to entry.privateKey
    }

    private fun generate() {
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            // TEE, not StrongBox: StrongBox signing can take hundreds of ms per connect,
            // and the TEE key is non-exportable as well.
            .build()
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, PROVIDER).run {
            initialize(spec)
            generateKeyPair()
        }
        Log.i(TAG, "SSH key created in the Android Keystore")
    }

    private fun storage(priv: PrivateKey): String = runCatching {
        val info = KeyFactory.getInstance(priv.algorithm, PROVIDER).getKeySpec(priv, KeyInfo::class.java)
        when (info.securityLevel) {
            KeyProperties.SECURITY_LEVEL_STRONGBOX -> "StrongBox"
            KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> "TEE"
            else -> "software"
        }
    }.getOrDefault("unknown")

    /** "dexvnc@SM-S918B": identifies the device model in authorized_keys, nothing personal. */
    private fun comment(): String = "dexvnc@" + Build.MODEL.replace(Regex("[^A-Za-z0-9._-]"), "_")

    private fun keyStore(): KeyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }
}
