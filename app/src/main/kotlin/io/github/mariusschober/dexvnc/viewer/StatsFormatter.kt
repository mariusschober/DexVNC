package io.github.mariusschober.dexvnc.viewer

import io.github.mariusschober.dexvnc.session.NativeSession
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Turns the ~1 Hz stats array from [NativeSession.Listener.onStats] into the lines drawn by
 * [StatsOverlay]. Pure Kotlin with no Android types, so it is unit-tested on the JVM.
 *
 * Missing or short arrays, negative values, infinities and NaN render as an en dash. Nothing throws.
 */
object StatsFormatter {

    private const val DASH = "–"
    private const val SEP = " · "
    private const val TIMES = "×"
    private const val MICRO = "µ"

    /** Quality value the native side reports for lossless encoding. */
    private const val LOSSLESS = -1f

    /** Overlay lines, top to bottom. [captureMode] is shown on the last line. */
    fun format(stats: FloatArray, captureMode: String): List<String> {
        val fps = stats.at(NativeSession.STAT_FPS)
        val ups = stats.at(NativeSession.STAT_UPS)
        val kbps = stats.at(NativeSession.STAT_KBPS)
        val decodeP50 = stats.at(NativeSession.STAT_DECODE_P50)
        val decodeP95 = stats.at(NativeSession.STAT_DECODE_P95)
        val presentP50 = stats.at(NativeSession.STAT_PRESENT_P50)
        val presentP95 = stats.at(NativeSession.STAT_PRESENT_P95)
        val rtt = stats.at(NativeSession.STAT_RTT_MS)
        val bw = stats.at(NativeSession.STAT_BW_MBPS)
        val encoding = stats.at(NativeSession.STAT_ENCODING)
        val quality = stats.at(NativeSession.STAT_QUALITY)
        val width = stats.at(NativeSession.STAT_FB_W)
        val height = stats.at(NativeSession.STAT_FB_H)
        val inputUs = stats.at(NativeSession.STAT_INPUT_US)
        val latencyP50 = stats.at(NativeSession.STAT_LATENCY_P50)
        val latencyP95 = stats.at(NativeSession.STAT_LATENCY_P95)

        val lines = ArrayList<String>(7)
        lines += "${countText(fps)} fps$SEP${countText(ups)} ups$SEP${throughputText(kbps)}"
        lines += "decode ${pairText(decodeP50, decodeP95)} ms${SEP}present ${pairText(presentP50, presentP95)} ms"
        lines += "rtt ${countText(rtt)} ms${SEP}bw ${bandwidthText(bw)}"
        lines += "${encodingText(encoding)} ${qualityText(quality)}$SEP${dimensionText(width)}$TIMES${dimensionText(height)}"
        lines += "input ${countText(inputUs)} ${MICRO}s"
        if (latencyP50 > 0f) {
            lines += "latency p50 ${countText(latencyP50)} / p95 ${countText(latencyP95)} ms"
        }
        lines += "keys: ${captureMode.ifBlank { DASH }}"
        return lines
    }

    /** Name of an RFB encoding number, as shown in the overlay. */
    internal fun encodingName(code: Int): String = when (code) {
        7 -> "Tight"
        16 -> "ZRLE"
        5 -> "Hextile"
        0 -> "Raw"
        1 -> "CopyRect"
        6 -> "Zlib"
        2 -> "RRE"
        else -> "enc $code"
    }

    /** Stat at [index], or NaN when the array is too short. */
    private fun FloatArray.at(index: Int): Float = if (index < size) this[index] else Float.NaN

    private fun isValid(value: Float): Boolean = !value.isNaN() && !value.isInfinite() && value >= 0f

    private fun countText(value: Float): String = if (isValid(value)) value.roundToInt().toString() else DASH

    private fun pairText(first: Float, second: Float): String = "${oneDecimal(first)}/${oneDecimal(second)}"

    private fun oneDecimal(value: Float): String {
        if (!isValid(value)) return DASH
        // Normalise -0.0 (not reachable through isValid, but cheap to keep the output clean).
        return String.format(Locale.ROOT, "%.1f", if (value == 0f) 0f else value)
    }

    private fun dimensionText(value: Float): String =
        if (isValid(value) && value >= 1f) value.roundToInt().toString() else DASH

    /** [kbitPerSecond] is kbit/s as documented on [NativeSession]; the overlay shows KB/s, then MB/s from 1000 KB/s. */
    private fun throughputText(kbitPerSecond: Float): String {
        if (!isValid(kbitPerSecond)) return "$DASH KB/s"
        val kilobytes = kbitPerSecond / 8f
        return if (kilobytes.roundToInt() >= 1000) {
            "${oneDecimal(kilobytes / 1000f)} MB/s"
        } else {
            "${kilobytes.roundToInt()} KB/s"
        }
    }

    private fun bandwidthText(mbitPerSecond: Float): String = when {
        !isValid(mbitPerSecond) -> "$DASH Mbit/s"
        mbitPerSecond < 10f -> "${oneDecimal(mbitPerSecond)} Mbit/s"
        else -> "${mbitPerSecond.roundToInt()} Mbit/s"
    }

    private fun encodingText(code: Float): String = if (isValid(code)) encodingName(code.roundToInt()) else DASH

    private fun qualityText(quality: Float): String = when {
        quality == LOSSLESS -> "lossless"
        isValid(quality) -> "q${quality.roundToInt()}"
        else -> "q$DASH"
    }
}
