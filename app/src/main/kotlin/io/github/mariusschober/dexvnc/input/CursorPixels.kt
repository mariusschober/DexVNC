package io.github.mariusschober.dexvnc.input

/**
 * Pure helpers for remote cursor images (non-premultiplied ARGB, row-major). No Android types, so
 * the rules are unit-tested on the JVM. Used by [CursorIcons].
 */
internal object CursorPixels {

    /**
     * True when there is nothing to draw: no pixels, a non-positive size, fewer pixels than
     * width*height, or every pixel of the image has alpha 0.
     */
    fun isHidden(argb: IntArray?, width: Int, height: Int): Boolean {
        if (argb == null || width <= 0 || height <= 0) return true
        val count = width.toLong() * height
        if (count > argb.size) return true
        for (i in 0 until count.toInt()) {
            if ((argb[i] ushr 24) != 0) return false
        }
        return true
    }

    /** Hotspot coordinate clamped into [0, size - 1]. PointerIcon rejects a hotspot outside the bitmap. */
    fun clampHotspot(hot: Int, size: Int): Int = hot.coerceIn(0, size - 1)

    /**
     * 64-bit FNV-1a over the first width*height pixels, one 32-bit word at a time. Deterministic, so
     * the same pixels give the same value in every run and on every JVM.
     */
    fun contentHash(argb: IntArray, width: Int, height: Int): Long {
        require(width > 0 && height > 0 && width.toLong() * height <= argb.size) { "argb is smaller than ${width}x$height" }
        var hash = FNV_OFFSET
        for (i in 0 until width * height) {
            hash = (hash xor (argb[i].toLong() and 0xFFFFFFFFL)) * FNV_PRIME
        }
        return hash
    }

    private const val FNV_PRIME = 0x100000001b3L
    private val FNV_OFFSET = 0xcbf29ce484222325UL.toLong()
}

/** Cache key for an icon. The same pixels with another size or hotspot is a different icon. */
internal data class CursorKey(val width: Int, val height: Int, val hotX: Int, val hotY: Int, val pixelHash: Long)
