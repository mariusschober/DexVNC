package io.github.mariusschober.dexvnc.viewer

import com.jcraft.jsch.JSchException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Test

/** The texts here are the real ones from Session.cpp, TigerVNC, bionic's strerror and JSch. */
class ConnectionProblemsTest {

    @Test
    fun `auth failures`() {
        assertEquals(Problem.WRONG_PASSWORD, ConnectionProblems.classifyAuth("Authentication failed"))
        assertEquals(Problem.WRONG_PASSWORD, ConnectionProblems.classifyAuth(null))
        assertEquals(Problem.BLOCKED, ConnectionProblems.classifyAuth("Too many security failures"))
        assertEquals(Problem.UNSUPPORTED_AUTH, ConnectionProblems.classifyAuth("Authentication cancelled"))
    }

    @Test
    fun `cannot reach the computer`() {
        fun classify(m: String) = ConnectionProblems.classify(m, wasConnected = false)
        assertEquals(Problem.NOT_FOUND, classify("Cannot resolve office.local: No address associated with hostname"))
        assertEquals(Problem.REFUSED, classify("Cannot connect to 192.168.1.20:5901: Connection refused"))
        assertEquals(Problem.NO_ANSWER, classify("Cannot connect to 10.255.255.1:5901: Connection timed out"))
        assertEquals(Problem.NO_ANSWER, classify("Cannot connect to 192.168.9.9:5901: No route to host"))
        assertEquals(Problem.NO_ANSWER, classify("Cannot connect to fd00::5:5901: Network is unreachable"))
    }

    @Test
    fun `something else answered`() {
        fun classify(m: String) = ConnectionProblems.classify(m, wasConnected = false)
        assertEquals(Problem.NOT_VNC, classify("Reading version failed, not an RFB server?"))
        assertEquals(Problem.NOT_VNC, classify("Server gave unsupported RFB protocol version 2.0"))
        assertEquals(Problem.UNSUPPORTED_AUTH, classify("No matching security types"))
        assertEquals(Problem.HUNG_UP, classify("The server closed the connection before the session started"))
    }

    @Test
    fun `a running session ends`() {
        fun classify(m: String?) = ConnectionProblems.classify(m, wasConnected = true)
        assertEquals(Problem.ENDED, classify("The server closed the connection"))
        assertEquals(Problem.DROPPED, classify("read: Connection reset by peer (104)"))
        assertEquals(Problem.DROPPED, classify("write: Broken pipe (32)"))
        assertEquals(Problem.DROPPED, classify("read: Connection timed out (110)"))
        assertEquals(Problem.OTHER, classify(null))
        assertEquals(Problem.OTHER, classify("poll: Bad file descriptor"))
    }

    @Test
    fun `ssh tunnel cannot be opened`() {
        assertEquals(
            Problem.NOT_FOUND,
            ConnectionProblems.classifySsh(JSchException("java.net.UnknownHostException: nope.invalid", UnknownHostException("nope.invalid"))),
        )
        assertEquals(
            Problem.REFUSED,
            ConnectionProblems.classifySsh(
                JSchException(
                    "java.net.ConnectException: failed to connect to /192.168.1.5 (port 22): connect failed: ECONNREFUSED (Connection refused)",
                    ConnectException("connect failed: ECONNREFUSED (Connection refused)"),
                ),
            ),
        )
        assertEquals(
            Problem.NO_ANSWER,
            ConnectionProblems.classifySsh(JSchException("java.net.SocketTimeoutException: connect timed out", SocketTimeoutException())),
        )
        assertEquals(Problem.NO_ANSWER, ConnectionProblems.classifySsh(JSchException("timeout: socket is not established")))
        assertEquals(Problem.OTHER, ConnectionProblems.classifySsh(JSchException("Algorithm negotiation fail")))
        assertEquals(Problem.OTHER, ConnectionProblems.classifySsh(null))
    }
}
