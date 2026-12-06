package io.github.mariusschober.dexvnc.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionJsonTest {

    private val full = StoredConnection(
        id = 7,
        name = "Desk \"main\" \\ 🖥 ünïcode\ttab\nline",
        host = "192.0.2.10",
        port = 5901,
        pw = "c2VjcmV0LWJsb2I=",
        viewOnly = true,
        autoSelect = false,
        qualityLevel = 3,
        remoteResize = false,
        captureKeyboard = false,
        lastUsed = 1_700_000_000_000L,
        sshEnabled = true,
        sshHost = "ssh.example.test",
        sshPort = 2222,
        sshUser = "alice",
        sshHostKey = "SHA256:AAAA+/==",
    )

    private fun roundTrip(vararg items: StoredConnection): List<StoredConnection> =
        ConnectionJson.decode(ConnectionJson.encode(items.toList()))

    @Test
    fun roundTripPreservesEveryField() {
        assertEquals(listOf(full), roundTrip(full))
    }

    @Test
    fun roundTripWithoutPasswordKeepsItAbsent() {
        val plain = full.copy(id = 2, pw = null)
        val json = ConnectionJson.encode(listOf(plain))
        assertFalse("absent password must not be written", json.contains("\"pw\""))
        assertEquals(listOf(plain), ConnectionJson.decode(json))
    }

    @Test
    fun roundTripOfManyEntriesKeepsOrderAndSeparators() {
        val many = (1L..60L).map { i ->
            full.copy(id = i, name = "vps $i", host = "host$i.example.com", port = 5900 + i.toInt(), pw = if (i % 2 == 0L) "blob$i" else null)
        }
        assertEquals(many, ConnectionJson.decode(ConnectionJson.encode(many)))
    }

    @Test
    fun emptyListRoundTrips() {
        assertEquals("[]", ConnectionJson.encode(emptyList()))
        assertEquals(emptyList<StoredConnection>(), ConnectionJson.decode("[]"))
        assertEquals(emptyList<StoredConnection>(), ConnectionJson.decode(" \n\t[ ]  \r\n"))
    }

    @Test
    fun encodedFormIsAFlatArrayOfObjects() {
        val json = ConnectionJson.encode(listOf(full))
        assertTrue(json.startsWith("[{\"id\":7,\"name\":\"Desk \\\"main\\\""))
        assertTrue(json.contains("\"port\":5901"))
        assertTrue(json.contains("\"pw\":\"c2VjcmV0LWJsb2I=\""))
        assertTrue(
            json.endsWith(
                "\"lastUsed\":1700000000000,\"sshEnabled\":true,\"sshHost\":\"ssh.example.test\"," +
                    "\"sshPort\":2222,\"sshUser\":\"alice\",\"sshHostKey\":\"SHA256:AAAA+/==\"}]",
            ),
        )
    }

    @Test
    fun sshFieldsRoundTripUnchanged() {
        val tunnel = full.copy(id = 9, sshEnabled = false, sshHost = "ssh.example.test", sshPort = 22, sshUser = "bob", sshHostKey = "")
        assertEquals(listOf(tunnel), roundTrip(tunnel))
        val escaped = full.copy(sshHost = "odd\"host\\", sshUser = "a\tb", sshHostKey = "SHA256:\u0001x")
        assertEquals(listOf(escaped), roundTrip(escaped))
    }

    @Test
    fun entriesSavedBeforeSshHaveSshDefaults() {
        val old = """[{"id":5,"name":"old","host":"127.0.0.1","port":5901,"pw":"blob","viewOnly":true,""" +
            """"autoSelect":false,"qualityLevel":3,"remoteResize":false,"captureKeyboard":false,"lastUsed":12}]"""
        assertEquals(
            listOf(
                StoredConnection(
                    id = 5,
                    name = "old",
                    host = "127.0.0.1",
                    port = 5901,
                    pw = "blob",
                    viewOnly = true,
                    autoSelect = false,
                    qualityLevel = 3,
                    remoteResize = false,
                    captureKeyboard = false,
                    lastUsed = 12,
                ),
            ),
            ConnectionJson.decode(old),
        )
    }

    @Test
    fun invalidSshPortFallsBackToPort22() {
        for (value in listOf("0", "-1", "65536", "70000", "\"2222\"", "null", "\"x\"")) {
            val text = """[{"id":1,"host":"h","sshPort":$value}]"""
            assertEquals("sshPort $value", 22, ConnectionJson.decode(text).single().sshPort)
        }
        assertEquals(1, ConnectionJson.decode("""[{"id":1,"host":"h","sshPort":1}]""").single().sshPort)
        assertEquals(65535, ConnectionJson.decode("""[{"id":1,"host":"h","sshPort":65535}]""").single().sshPort)
        assertEquals(2222, ConnectionJson.decode("""[{"id":1,"host":"h","sshPort":2222.0}]""").single().sshPort)
    }

    @Test
    fun wrongSshTypesFallBackToDefaults() {
        val parsed = ConnectionJson.decode(
            """[{"id":1,"host":"h","sshEnabled":"yes","sshHost":42,"sshUser":null,"sshHostKey":["x"]}]""",
        ).single()
        assertFalse(parsed.sshEnabled)
        assertEquals("", parsed.sshHost)
        assertEquals("", parsed.sshUser)
        assertEquals("", parsed.sshHostKey)
    }

    @Test
    fun controlCharactersAreEscapedAndSurviveRoundTrip() {
        val odd = full.copy(name = "a\u0000b\u0001c\u001Fd\u0008e\u000Cf\rg\"h\\i/j")
        val json = ConnectionJson.encode(listOf(odd))
        assertFalse("raw control characters must not appear", json.any { it < ' ' })
        assertEquals(listOf(odd), ConnectionJson.decode(json))
    }

    @Test
    fun escapesAreDecoded() {
        val text = """[{"id":2,"name":"\"\\\/\b\f\n\r\t","host":"h"}]"""
        val name = ConnectionJson.decode(text).single().name
        assertEquals("\"\\/\b\u000C\n\r\t", name)
    }

    @Test
    fun unicodeEscapesIncludingSurrogatePairsAreDecoded() {
        val text = """[{"id":2,"name":"Caf\u00e9 \ud83d\udda5","host":"h"}]"""
        assertEquals("Café 🖥", ConnectionJson.decode(text).single().name)
    }

    @Test
    fun unknownKeysAreIgnoredWhateverTheirValue() {
        val text = """[{"id":3,"host":"h","extra":{"a":[1,2.5,-3e2,true,false,null]},"flag":null}]"""
        val parsed = ConnectionJson.decode(text).single()
        assertEquals(StoredConnection(id = 3, name = "h", host = "h", port = 5900), parsed)
    }

    @Test
    fun missingOptionalFieldsUseDefaults() {
        val parsed = ConnectionJson.decode("""[{"id":5,"host":"h"}]""").single()
        assertEquals(
            StoredConnection(
                id = 5,
                name = "h",
                host = "h",
                port = 5900,
                pw = null,
                viewOnly = false,
                autoSelect = true,
                qualityLevel = 8,
                remoteResize = true,
                captureKeyboard = true,
                lastUsed = 0,
            ),
            parsed,
        )
    }

    @Test
    fun blankNameFallsBackToHost() {
        assertEquals("h", ConnectionJson.decode("""[{"id":1,"host":"h","name":"   "}]""").single().name)
    }

    @Test
    fun entriesWithoutUsableIdOrHostAreSkipped() {
        val text = """[{"host":"no-id"}, {"id":0,"host":"zero"}, {"id":2}, {"id":3,"host":""}, "junk", 42, {"id":4,"host":"kept"}]"""
        assertEquals(listOf("kept"), ConnectionJson.decode(text).map { it.host })
    }

    @Test
    fun invalidPortFallsBackToDefault() {
        assertEquals(5900, ConnectionJson.decode("""[{"id":1,"host":"h","port":0}]""").single().port)
        assertEquals(5900, ConnectionJson.decode("""[{"id":1,"host":"h","port":70000}]""").single().port)
        assertEquals(5900, ConnectionJson.decode("""[{"id":1,"host":"h","port":"5901"}]""").single().port)
        assertEquals(5901, ConnectionJson.decode("""[{"id":1,"host":"h","port":5901.0}]""").single().port)
    }

    @Test
    fun qualityIsClampedToZeroToNine() {
        assertEquals(9, ConnectionJson.decode("""[{"id":1,"host":"h","qualityLevel":42}]""").single().qualityLevel)
        assertEquals(0, ConnectionJson.decode("""[{"id":1,"host":"h","qualityLevel":-3}]""").single().qualityLevel)
    }

    @Test
    fun wrongTypesFallBackToDefaults() {
        val parsed = ConnectionJson.decode(
            """[{"id":1,"host":"h","viewOnly":"yes","autoSelect":0,"pw":"","lastUsed":"never"}]""",
        ).single()
        assertFalse(parsed.viewOnly)
        assertTrue(parsed.autoSelect)
        assertEquals(null, parsed.pw)
        assertEquals(0L, parsed.lastUsed)
    }

    @Test
    fun malformedDocumentsAreRejected() {
        val malformed = listOf(
            "",
            "   ",
            "{",
            "{}",
            "\"text\"",
            "[1,]",
            "[] x",
            "[01]",
            "[-]",
            "[1.]",
            "[1e]",
            "[tru]",
            "[\"unterminated]",
            "[\"a\nb\"]",
            "[\"\\x\"]",
            "[\"\\u12G4\"]",
            "[{\"id\" 1}]",
            "[{\"id\":1 \"host\":\"h\"}]",
            "[{\"id\":1,}]",
        )
        for (text in malformed) {
            assertThrows("should reject: $text", IllegalArgumentException::class.java) {
                ConnectionJson.decode(text)
            }
        }
    }

    @Test
    fun deepNestingIsRejected() {
        val deep = "[".repeat(40) + "]".repeat(40)
        assertThrows(IllegalArgumentException::class.java) { ConnectionJson.decode(deep) }
    }

    @Test
    fun errorMessagesDoNotEchoTheDocument() {
        val secretish = """[{"pw":"SECRETBLOB-XYZ"""
        val error = assertThrows(IllegalArgumentException::class.java) { ConnectionJson.decode(secretish) }
        assertFalse(error.message.orEmpty().contains("SECRETBLOB"))
    }
}
