package io.github.mariusschober.dexvnc.ssh

import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import android.util.Log
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.Identity
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchChangedHostKeyException
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.JSchUnknownHostKeyException
import com.jcraft.jsch.Logger
import com.jcraft.jsch.Session
import com.jcraft.jsch.SocketFactory
import com.jcraft.jsch.UserInfo
import io.github.mariusschober.dexvnc.BuildConfig
import java.io.Closeable
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * One SSH connection carrying one VNC stream, like `ssh -L` on the Mac but without a local
 * listener: the forwarded channel is joined to an AF_UNIX socketpair, and the native session
 * speaks RFB over the other end ([nativeFd]). No port is opened on the phone, so no other
 * app can use the tunnel.
 *
 * Latency details that matter here (docs/ENVIRONMENT.md §6):
 * - TCP_NODELAY on our socket, and a one-shot `exec true` session so that sshd calls
 *   ssh_packet_set_interactive() and turns Nagle off on its side too. A forward-only
 *   connection (`ssh -N`) keeps Nagle on at the server and costs about one RTT.
 * - AES-GCM (hardware AES on ARMv8), no compression (VNC data is already compressed).
 *
 * [open] and [close] block (network, Keystore signing): call them off the main thread.
 */
class SshTunnel private constructor(
    private val session: Session,
    private val appEnd: FileDescriptor,
    nativeFd: Int,
) : Closeable {

    data class Params(
        val host: String,
        val port: Int,
        val user: String,
        /** "SHA256:…" or empty when the server is not trusted yet. */
        val pinnedHostKey: String,
        /** The VNC server as seen from the SSH server, e.g. 127.0.0.1:5902. */
        val targetHost: String,
        val targetPort: Int,
    )

    /** Why [open] failed. Only [Network] is worth an automatic retry. */
    sealed class Failure(message: String, cause: Throwable? = null) : Exception(message, cause) {
        /** First connection: the user must compare and accept [fingerprint]. */
        class UnknownHostKey(val fingerprint: String) : Failure("unknown host key $fingerprint")
        /** The server presents a different key than the pinned one. Never retried. */
        class HostKeyChanged(val expected: String, val actual: String) : Failure("host key changed")
        /** The server refused the phone's key (not in authorized_keys). Never retried. */
        class AuthRejected(cause: Throwable) : Failure("public key refused", cause)
        /** Logged in, but the forward to the VNC port was refused (e.g. permitopen). */
        class ForwardRefused(cause: Throwable) : Failure("forward refused", cause)
        class Network(cause: Throwable) : Failure(cause.message ?: cause.javaClass.simpleName, cause)
    }

    private val closed = AtomicBoolean(false)
    private val nativeFd = AtomicInteger(nativeFd)

    /**
     * The native session's end of the socketpair, handed out once: the caller owns it from
     * then on (NativeSession.connect closes it in every case). -1 when already taken.
     * Not taken by the time of [close], it is closed there.
     */
    fun takeNativeFd(): Int = nativeFd.getAndSet(-1)

    val isConnected: Boolean get() = session.isConnected

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        // shutdown() first: it wakes the JSch thread blocked in read() on our end.
        runCatching { Os.shutdown(appEnd, OsConstants.SHUT_RDWR) }
        runCatching { session.disconnect() }
        runCatching { Os.close(appEnd) }
        val fd = nativeFd.getAndSet(-1)
        if (fd >= 0) runCatching { ParcelFileDescriptor.adoptFd(fd).close() }
    }

    companion object {
        private const val TAG = "DexVNC/Ssh"
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val KEEPALIVE_MS = 10_000
        private const val KEEPALIVE_MAX = 3

        init {
            JSch.setLogger(object : Logger {
                override fun isEnabled(level: Int) = level >= Logger.WARN
                override fun log(level: Int, message: String) {
                    Log.w(TAG, "jsch: $message")
                }
            })
        }

        @Throws(Failure::class)
        fun open(p: Params): SshTunnel {
            val hostKeys = PinnedHostKey(p.pinnedHostKey)
            val jsch = JSch().apply {
                hostKeyRepository = hostKeys
                addIdentity(KeystoreIdentity(), null)
            }
            val session = jsch.getSession(p.user, p.host, p.port).apply {
                setConfig("StrictHostKeyChecking", "yes")
                setConfig("PreferredAuthentications", "publickey")
                // ECDSA first, so the pinned fingerprint is always the same key type. JSch
                // drops algorithms the platform lacks (ssh-ed25519 needs BouncyCastle).
                setConfig("server_host_key", "ecdsa-sha2-nistp256,rsa-sha2-512,rsa-sha2-256")
                setConfig("cipher.c2s", CIPHERS)
                setConfig("cipher.s2c", CIPHERS)
                setConfig("compression.c2s", "none")
                setConfig("compression.s2c", "none")
                setSocketFactory(LowLatencySocketFactory)
                setServerAliveInterval(KEEPALIVE_MS)
                setServerAliveCountMax(KEEPALIVE_MAX)
                setDaemonThread(true)
                userInfo = NoPrompts
            }

            // The public half only: what the server's authorized_keys needs. Debug builds log
            // the whole line, so the dev loop can install it without reading the screen.
            SshKeys.info().let { key ->
                Log.i(TAG, "connecting as ${p.user} with the phone key ${key.fingerprint} (${key.storage})")
                if (BuildConfig.DEBUG) Log.i(TAG, "phone key: ${key.publicKeyLine}")
            }
            val t0 = System.nanoTime()
            try {
                session.connect(CONNECT_TIMEOUT_MS)
            } catch (e: JSchUnknownHostKeyException) {
                throw Failure.UnknownHostKey(hostKeys.presented ?: "?")
            } catch (e: JSchChangedHostKeyException) {
                throw Failure.HostKeyChanged(p.pinnedHostKey, hostKeys.presented ?: "?")
            } catch (e: JSchException) {
                val msg = e.message.orEmpty()
                throw if (msg.startsWith("Auth fail") || msg.startsWith("Auth cancel")) Failure.AuthRejected(e)
                else Failure.Network(e)
            }
            val tLogin = System.nanoTime()

            try {
                setServerNoDelay(session)
            } catch (e: Exception) {
                // Only latency is at stake; the tunnel still works.
                Log.w(TAG, "could not start the no-delay session: $e")
            }
            val tNoDelay = System.nanoTime()

            val appEnd = FileDescriptor()
            val nativeEnd = FileDescriptor()
            try {
                Os.socketpair(OsConstants.AF_UNIX, OsConstants.SOCK_STREAM, 0, appEnd, nativeEnd)
            } catch (e: Exception) {
                session.disconnect()
                throw Failure.Network(e)
            }
            val nativeFd = try {
                // dup + detach: an int the native side owns; our FileDescriptor copy is closed.
                ParcelFileDescriptor.dup(nativeEnd).detachFd()
            } catch (e: Exception) {
                runCatching { Os.close(appEnd) }
                session.disconnect()
                throw Failure.Network(e)
            } finally {
                runCatching { Os.close(nativeEnd) }
            }

            val forward = session.getStreamForwarder(p.targetHost, p.targetPort)
            try {
                forward.setInputStream(FileInputStream(appEnd))
                forward.setOutputStream(EofOnClose(appEnd))
                // With an input stream, connect() only starts the channel thread, which then
                // asks the server to open the forward. Wait for the answer so a refusal
                // (permitopen, nothing listening) is reported as such and not as a VNC error.
                forward.connect(CONNECT_TIMEOUT_MS)
                val deadline = System.nanoTime() + CONNECT_TIMEOUT_MS * 1_000_000L
                while (!forward.isConnected && !forward.isClosed && System.nanoTime() < deadline) Thread.sleep(2)
                if (!forward.isConnected) throw JSchException("channel is not opened")
            } catch (e: JSchException) {
                runCatching { Os.close(appEnd) }
                runCatching { ParcelFileDescriptor.adoptFd(nativeFd).close() }
                session.disconnect()
                throw Failure.ForwardRefused(e)
            }
            val tForward = System.nanoTime()
            Log.i(
                TAG,
                "tunnel up: login ${ms(tLogin - t0)} ms, no-delay ${ms(tNoDelay - tLogin)} ms, " +
                    "forward ${ms(tForward - tNoDelay)} ms, host key ${session.hostKey?.type}",
            )
            return SshTunnel(session, appEnd, nativeFd)
        }

        /**
         * sshd enables TCP_NODELAY on its socket only when a session (shell/exec) starts.
         * A command that exits at once is enough: the option stays for the connection, and
         * no process is left behind on the server (unlike `sleep`). With a timeout, JSch
         * waits for the reply to the exec request, and sshd sets the option before it
         * replies, so there is no need to wait for `true` to exit; its channel closes by itself.
         */
        private fun setServerNoDelay(session: Session) {
            val exec = session.openChannel("exec") as ChannelExec
            exec.setCommand("true")
            exec.setInputStream(null)
            exec.connect(CONNECT_TIMEOUT_MS)
        }

        private fun ms(ns: Long) = ns / 1_000_000

        private const val CIPHERS = "aes128-gcm@openssh.com,aes256-gcm@openssh.com,aes128-ctr,aes256-ctr"
    }

    /** One pinned key per connection; records what the server presented for the trust dialog. */
    private class PinnedHostKey(private val pin: String) : HostKeyRepository {
        @Volatile var presented: String? = null

        override fun check(host: String?, key: ByteArray?): Int {
            val fp = key?.let(SshWire::fingerprint) ?: return HostKeyRepository.NOT_INCLUDED
            presented = fp
            return when {
                pin.isEmpty() -> HostKeyRepository.NOT_INCLUDED
                pin == fp -> HostKeyRepository.OK
                else -> HostKeyRepository.CHANGED
            }
        }

        override fun add(hostkey: HostKey?, ui: UserInfo?) = Unit
        override fun remove(host: String?, type: String?) = Unit
        override fun remove(host: String?, type: String?, key: ByteArray?) = Unit
        override fun getKnownHostsRepositoryID(): String = "dexvnc-pinned"
        override fun getHostKey(): Array<HostKey> = emptyArray()
        override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()
    }

    /** The Keystore key as a JSch identity: JSch never sees private key material. */
    private class KeystoreIdentity : Identity {
        override fun setPassphrase(passphrase: ByteArray?) = true
        override fun getPublicKeyBlob(): ByteArray = SshKeys.publicBlob()
        override fun getSignature(data: ByteArray): ByteArray = SshKeys.sign(data)
        override fun getSignature(data: ByteArray, alg: String?): ByteArray = SshKeys.sign(data)
        override fun getAlgName(): String = SshWire.ECDSA_P256
        override fun getName(): String = "android-keystore"
        override fun isEncrypted() = false
        override fun clear() = Unit
    }

    /**
     * The channel's output into our socket end. JSch closes it when the server ends the
     * forward or the SSH connection drops; shutting down the write side turns that into EOF
     * for the native session, which then reports the disconnect. (A plain FileOutputStream
     * built from a FileDescriptor does not own it, so its close() would do nothing.)
     */
    private class EofOnClose(private val fd: FileDescriptor) : FileOutputStream(fd) {
        override fun close() {
            runCatching { Os.shutdown(fd, OsConstants.SHUT_WR) }
        }
    }

    /** No interactive prompts: unknown keys and passphrases are handled by the caller. */
    private object NoPrompts : UserInfo {
        override fun getPassphrase(): String? = null
        override fun getPassword(): String? = null
        override fun promptPassword(message: String?) = false
        override fun promptPassphrase(message: String?) = false
        override fun promptYesNo(message: String?) = false
        override fun showMessage(message: String?) = Unit
    }

    private object LowLatencySocketFactory : SocketFactory {
        override fun createSocket(host: String, port: Int): Socket = Socket().apply {
            tcpNoDelay = true
            keepAlive = true
            trafficClass = 0x10 // IPTOS_LOWDELAY
            connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
        }

        override fun getInputStream(socket: Socket): InputStream = socket.getInputStream()
        override fun getOutputStream(socket: Socket): OutputStream = socket.getOutputStream()
    }
}
