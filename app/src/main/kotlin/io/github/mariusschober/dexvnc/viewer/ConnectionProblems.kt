package io.github.mariusschober.dexvnc.viewer

import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** What went wrong, in the user's terms. Each one has its own title, explanation and next step. */
enum class Problem {
    /** The address name doesn't resolve. */
    NOT_FOUND,
    /** The computer answered, but nothing listens on that port. */
    REFUSED,
    /** No answer at all: switched off, another network, firewall. */
    NO_ANSWER,
    /** Something listens there, but it isn't an RFB server. */
    NOT_VNC,
    /** The server hung up before the session started. */
    HUNG_UP,
    /** The server ended a running session. */
    ENDED,
    /** A running session's network went away. */
    DROPPED,
    /** The server wants a user name or a security type this app doesn't offer. */
    UNSUPPORTED_AUTH,
    /** Xvnc's blacklist: "Too many security failures". */
    BLOCKED,
    WRONG_PASSWORD,
    /** This phone has no network at all (decided by the viewer from ConnectivityManager). */
    OFFLINE,
    OTHER,
}

/**
 * Turns the native session's and the SSH library's messages into a [Problem]. Pure, so the
 * wording that users see is covered by unit tests against the real message texts
 * (Session.cpp, TigerVNC's CConnection, JSch, bionic's strerror).
 */
object ConnectionProblems {

    /** A session that ended with STATE_AUTH_FAILED. */
    fun classifyAuth(message: String?): Problem {
        val m = message.orEmpty()
        return when {
            m.contains("Too many security failures", ignoreCase = true) -> Problem.BLOCKED
            // CConn refuses user-name schemes; TigerVNC reports that as a cancelled sign-in.
            m.contains("cancelled", ignoreCase = true) -> Problem.UNSUPPORTED_AUTH
            else -> Problem.WRONG_PASSWORD
        }
    }

    /** A session that ended with STATE_ERROR or STATE_DISCONNECTED. */
    fun classify(message: String?, wasConnected: Boolean): Problem {
        val m = message.orEmpty()
        return when {
            m.startsWith("Cannot resolve") -> Problem.NOT_FOUND
            m.contains("No matching security types") -> Problem.UNSUPPORTED_AUTH
            m.contains("not an RFB server") || m.contains("unsupported RFB protocol") -> Problem.NOT_VNC
            m.contains("before the session started") -> Problem.HUNG_UP
            m.contains("closed the connection") -> if (wasConnected) Problem.ENDED else Problem.HUNG_UP
            m.contains("Connection refused") -> Problem.REFUSED
            NETWORK_GONE.any { m.contains(it, ignoreCase = true) } ->
                if (wasConnected) Problem.DROPPED else Problem.NO_ANSWER
            else -> Problem.OTHER
        }
    }

    /** Opening the SSH tunnel failed for a network reason (SshTunnel.Failure.Network). */
    fun classifySsh(error: Throwable?): Problem {
        val chain = generateSequence(error) { it.cause }.take(8).toList()
        val text = chain.joinToString(" | ") { "${it.javaClass.simpleName}: ${it.message.orEmpty()}" }
        return when {
            chain.any { it is UnknownHostException } || text.contains("UnknownHostException") -> Problem.NOT_FOUND
            text.contains("ECONNREFUSED") || text.contains("Connection refused") -> Problem.REFUSED
            chain.any { it is SocketTimeoutException || it is NoRouteToHostException } -> Problem.NO_ANSWER
            chain.any { it is ConnectException } -> Problem.NO_ANSWER
            // JSch: "timeout: socket is not established".
            text.contains("timeout", ignoreCase = true) -> Problem.NO_ANSWER
            NETWORK_GONE.any { text.contains(it, ignoreCase = true) } -> Problem.NO_ANSWER
            else -> Problem.OTHER
        }
    }

    /** strerror texts (bionic) and errno names that mean the other side can't be reached. */
    private val NETWORK_GONE = listOf(
        "timed out", "ETIMEDOUT", "No route to host", "EHOSTUNREACH", "unreachable", "ENETUNREACH",
        "Connection reset", "ECONNRESET", "Broken pipe", "EPIPE", "connection abort", "ECONNABORTED",
    )
}
