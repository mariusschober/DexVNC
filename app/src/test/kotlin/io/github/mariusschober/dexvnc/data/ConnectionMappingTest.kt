package io.github.mariusschober.dexvnc.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ConnectionMappingTest {

    @Test
    fun everyFieldIncludingSshSurvivesAMappingRoundTrip() {
        val connection = Connection(
            id = 4,
            name = "Desk",
            host = "127.0.0.1",
            port = 5901,
            password = "fixture-password",
            viewOnly = true,
            autoSelect = false,
            qualityLevel = 2,
            remoteResize = false,
            captureKeyboard = false,
            lastUsed = 1_700_000_000_000L,
            sshEnabled = true,
            sshHost = "ssh.example.test",
            sshPort = 2222,
            sshUser = "alice",
            sshHostKey = "SHA256:AAAA",
        )
        val stored = connection.toStored("blob")
        assertEquals(
            StoredConnection(
                id = 4,
                name = "Desk",
                host = "127.0.0.1",
                port = 5901,
                pw = "blob",
                viewOnly = true,
                autoSelect = false,
                qualityLevel = 2,
                remoteResize = false,
                captureKeyboard = false,
                lastUsed = 1_700_000_000_000L,
                sshEnabled = true,
                sshHost = "ssh.example.test",
                sshPort = 2222,
                sshUser = "alice",
                sshHostKey = "SHA256:AAAA",
            ),
            stored,
        )
        assertEquals(connection, stored.toConnection("fixture-password"))
    }
}
