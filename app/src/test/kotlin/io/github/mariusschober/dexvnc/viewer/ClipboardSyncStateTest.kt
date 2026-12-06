package io.github.mariusschober.dexvnc.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardSyncStateTest {

    @Test
    fun newLocalTextIsSentOnceEvenWhenTheListenerFiresAgain() {
        val state = ClipboardSyncState()
        assertTrue(state.shouldSendLocal("hello"))
        assertFalse(state.shouldSendLocal("hello"))
    }

    @Test
    fun remoteTextIsNotSentBackWhenTheClipboardListenerEchoesIt() {
        val state = ClipboardSyncState()
        assertTrue(state.shouldApplyRemote("from server"))
        assertFalse(state.shouldSendLocal("from server"))
    }

    @Test
    fun localTextIsNotAppliedBackWhenTheServerEchoesIt() {
        val state = ClipboardSyncState()
        assertTrue(state.shouldSendLocal("from mac"))
        assertFalse(state.shouldApplyRemote("from mac"))
    }

    @Test
    fun changesKeepFlowingInBothDirections() {
        val state = ClipboardSyncState()
        assertTrue(state.shouldSendLocal("a"))
        assertTrue(state.shouldApplyRemote("b"))
        assertTrue(state.shouldSendLocal("c"))
        // "a" was synced long ago, but the last sync was "c", so it is new again.
        assertTrue(state.shouldApplyRemote("a"))
        assertEquals("a", state.lastSynced)
    }

    @Test
    fun emptyTextIsNeverSynced() {
        val state = ClipboardSyncState()
        assertFalse(state.shouldSendLocal(""))
        assertFalse(state.shouldApplyRemote(""))
        assertNull(state.lastSynced)
    }

    @Test
    fun textUnderTheCapIsReturnedUnchanged() {
        val state = ClipboardSyncState(maxBytes = 10)
        assertEquals("hello", state.truncate("hello"))
        assertEquals("0123456789", state.truncate("0123456789"))
    }

    @Test
    fun asciiIsCutAtTheByteCap() {
        assertEquals("0123456789", ClipboardSyncState(maxBytes = 10).truncate("0123456789abcdef"))
    }

    @Test
    fun capCountsUtf8BytesNotChars() {
        // 'e acute' is 2 bytes and 'euro sign' is 3 bytes in UTF-8.
        assertEquals("éé", ClipboardSyncState(maxBytes = 5).truncate("ééé"))
        assertEquals("€", ClipboardSyncState(maxBytes = 4).truncate("€€"))
    }

    @Test
    fun truncationNeverSplitsASurrogatePair() {
        val emoji = "😀" // U+1F600: 4 bytes in UTF-8, two UTF-16 units
        assertEquals("a", ClipboardSyncState(maxBytes = 4).truncate("a$emoji"))
        assertEquals("a$emoji", ClipboardSyncState(maxBytes = 5).truncate("a${emoji}b"))
        assertEquals(emoji, ClipboardSyncState(maxBytes = 4).truncate("$emoji$emoji"))
        for (cap in 0..12) {
            val cut = ClipboardSyncState(maxBytes = cap).truncate("x$emoji$emoji")
            assertTrue("cap $cap", cut.toByteArray(Charsets.UTF_8).size <= cap)
            assertFalse(
                "cap $cap ends in a lone high surrogate",
                cut.isNotEmpty() && Character.isHighSurrogate(cut.last()),
            )
        }
    }

    @Test
    fun whatIsRecordedIsTheCutTextSoTheEchoOfTheCutCopyIsSuppressed() {
        val state = ClipboardSyncState(maxBytes = 3)
        assertTrue(state.shouldApplyRemote("abcdef"))
        assertEquals("abc", state.lastSynced)
        assertFalse(state.shouldSendLocal("abc"))
    }

    @Test
    fun defaultCapIs256KiB() {
        assertEquals(256 * 1024, ClipboardSyncState.MAX_BYTES)
        val huge = "x".repeat(ClipboardSyncState.MAX_BYTES + 1000)
        assertEquals(ClipboardSyncState.MAX_BYTES, ClipboardSyncState().truncate(huge).length)
    }
}
