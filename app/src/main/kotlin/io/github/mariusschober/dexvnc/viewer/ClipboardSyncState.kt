package io.github.mariusschober.dexvnc.viewer

/**
 * Echo-loop prevention and the size cap for [ClipboardBridge]. Pure Kotlin, no Android types.
 *
 * [lastSynced] is the text most recently exchanged in either direction. Writing a remote value to the
 * Android clipboard fires the local listener with that same text, and so does the server echoing a
 * local copy back; comparing against [lastSynced] stops both from bouncing forever.
 *
 * Empty text is never synced. Text is capped at [maxBytes] of UTF-8 before comparing or sending, so what
 * is recorded is exactly what is sent or applied. Call from the main thread only.
 */
class ClipboardSyncState(private val maxBytes: Int = MAX_BYTES) {

    /** The text last sent to or applied from the other side, after capping. Null before the first sync. */
    var lastSynced: String? = null
        private set

    /** True if [text] is new and should go to the server. Records it as synced. */
    fun shouldSendLocal(text: String): Boolean = accept(truncate(text))

    /** True if [text] is new and should be put on the local clipboard. Records it as synced. */
    fun shouldApplyRemote(text: String): Boolean = accept(truncate(text))

    /**
     * Returns [text] cut to at most [maxBytes] of UTF-8, ending on a code point boundary: a surrogate pair
     * is never split. Returns [text] itself when it already fits.
     */
    fun truncate(text: String): String {
        var bytes = 0
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            val size = utf8Size(codePoint)
            if (bytes + size > maxBytes) return text.substring(0, index)
            bytes += size
            index += Character.charCount(codePoint)
        }
        return text
    }

    private fun accept(text: String): Boolean {
        if (text.isEmpty() || text == lastSynced) return false
        lastSynced = text
        return true
    }

    companion object {
        /** 256 KiB of UTF-8, in both directions. */
        const val MAX_BYTES = 256 * 1024

        /** UTF-8 length of one code point. An unpaired surrogate is counted as 3 bytes: an over-count, never an under-count. */
        private fun utf8Size(codePoint: Int): Int = when {
            codePoint < 0x80 -> 1
            codePoint < 0x800 -> 2
            codePoint < 0x10000 -> 3
            else -> 4
        }
    }
}
