package io.github.mariusschober.dexvnc.viewer

import io.github.mariusschober.dexvnc.session.NativeSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class StatsFormatterTest {

    private val dot = " · "
    private val dash = "–"

    /** A STAT_COUNT array with [entries] set. Everything else is NaN, so it shows as a dash. */
    private fun stats(vararg entries: Pair<Int, Float>): FloatArray {
        val array = FloatArray(NativeSession.STAT_COUNT) { Float.NaN }
        for ((index, value) in entries) array[index] = value
        return array
    }

    private fun fullStats(): FloatArray = stats(
        NativeSession.STAT_FPS to 60f,
        NativeSession.STAT_UPS to 58f,
        NativeSession.STAT_KBPS to 16_800f, // 16800 kbit/s = 2100 KB/s = 2.1 MB/s
        NativeSession.STAT_DECODE_P50 to 3.2f,
        NativeSession.STAT_DECODE_P95 to 7.9f,
        NativeSession.STAT_PRESENT_P50 to 1.1f,
        NativeSession.STAT_PRESENT_P95 to 2.0f,
        NativeSession.STAT_RTT_MS to 117f,
        NativeSession.STAT_BW_MBPS to 42f,
        NativeSession.STAT_ENCODING to 7f,
        NativeSession.STAT_QUALITY to 8f,
        NativeSession.STAT_FB_W to 2560f,
        NativeSession.STAT_FB_H to 1440f,
        NativeSession.STAT_INPUT_US to 180f,
    )

    @Test
    fun fullStatsFormatEveryLineInOrder() {
        assertEquals(
            listOf(
                "60 fps" + dot + "58 ups" + dot + "2.1 MB/s",
                "decode 3.2/7.9 ms" + dot + "present 1.1/2.0 ms",
                "rtt 117 ms" + dot + "bw 42 Mbit/s",
                "Tight q8" + dot + "2560×1440",
                "input 180 µs",
                "keys: Android keyboard capture",
            ),
            StatsFormatter.format(fullStats(), "Android keyboard capture"),
        )
    }

    @Test
    fun throughputBelowOneMegabyteIsShownInKilobytes() {
        // 800 kbit/s = 100 KB/s
        val line = StatsFormatter.format(stats(NativeSession.STAT_KBPS to 800f), "")[0]
        assertEquals(dash + " fps" + dot + dash + " ups" + dot + "100 KB/s", line)
    }

    @Test
    fun throughputShowsKilobytesUpToNineHundredNinetyNine() {
        // 7992 kbit/s = 999 KB/s
        val line = StatsFormatter.format(stats(NativeSession.STAT_KBPS to 7_992f), "")[0]
        assertTrue(line, line.endsWith(dot + "999 KB/s"))
    }

    @Test
    fun throughputSwitchesToMegabytesAtAThousandKilobytes() {
        // 8000 kbit/s = 1000 KB/s = 1.0 MB/s
        val line = StatsFormatter.format(stats(NativeSession.STAT_KBPS to 8_000f), "")[0]
        assertTrue(line, line.endsWith(dot + "1.0 MB/s"))
    }

    @Test
    fun negativeNaNAndInfiniteValuesShowAsDashes() {
        val lines = StatsFormatter.format(
            stats(
                NativeSession.STAT_FPS to -1f,
                NativeSession.STAT_UPS to Float.NaN,
                NativeSession.STAT_KBPS to Float.NaN,
                NativeSession.STAT_DECODE_P50 to -3f,
                NativeSession.STAT_DECODE_P95 to Float.POSITIVE_INFINITY,
            ),
            "",
        )
        assertEquals(dash + " fps" + dot + dash + " ups" + dot + dash + " KB/s", lines[0])
        assertEquals("decode " + dash + "/" + dash + " ms" + dot + "present " + dash + "/" + dash + " ms", lines[1])
    }

    @Test
    fun shortOrEmptyArraysDoNotThrow() {
        val short = StatsFormatter.format(floatArrayOf(60f, 58f, 16_800f), "")
        assertEquals("60 fps" + dot + "58 ups" + dot + "2.1 MB/s", short[0])
        assertEquals("decode " + dash + "/" + dash + " ms" + dot + "present " + dash + "/" + dash + " ms", short[1])
        assertEquals(6, short.size) // no latency line without a measurement
        assertEquals("keys: " + dash, short.last())

        val empty = StatsFormatter.format(FloatArray(0), "x")
        assertEquals(dash + " fps" + dot + dash + " ups" + dot + dash + " KB/s", empty[0])
        assertEquals("keys: x", empty.last())
    }

    @Test
    fun latencyLineAppearsOnlyAfterAMeasurement() {
        val measured = StatsFormatter.format(
            stats(NativeSession.STAT_LATENCY_P50 to 131f, NativeSession.STAT_LATENCY_P95 to 160f),
            "x",
        )
        assertEquals(7, measured.size)
        assertEquals("latency p50 131 / p95 160 ms", measured[5])
        assertEquals("keys: x", measured[6])

        val notMeasured = StatsFormatter.format(
            stats(NativeSession.STAT_LATENCY_P50 to 0f, NativeSession.STAT_LATENCY_P95 to 0f),
            "x",
        )
        assertEquals(6, notMeasured.size)
        assertFalse(notMeasured.any { it.startsWith("latency") })
    }

    @Test
    fun knownEncodingsHaveNames() {
        assertEquals("Tight", StatsFormatter.encodingName(7))
        assertEquals("ZRLE", StatsFormatter.encodingName(16))
        assertEquals("Hextile", StatsFormatter.encodingName(5))
        assertEquals("Raw", StatsFormatter.encodingName(0))
        assertEquals("CopyRect", StatsFormatter.encodingName(1))
        assertEquals("Zlib", StatsFormatter.encodingName(6))
        assertEquals("RRE", StatsFormatter.encodingName(2))
    }

    @Test
    fun unknownEncodingShowsItsNumber() {
        assertEquals("enc 99", StatsFormatter.encodingName(99))
        val line = StatsFormatter.format(
            stats(NativeSession.STAT_ENCODING to 99f, NativeSession.STAT_QUALITY to 8f),
            "",
        )[3]
        assertEquals("enc 99 q8" + dot + dash + "×" + dash, line)
    }

    @Test
    fun losslessQualityIsNamedAndDimensionsAreShown() {
        val line = StatsFormatter.format(
            stats(
                NativeSession.STAT_ENCODING to 16f,
                NativeSession.STAT_QUALITY to -1f,
                NativeSession.STAT_FB_W to 1920f,
                NativeSession.STAT_FB_H to 1080f,
            ),
            "",
        )[3]
        assertEquals("ZRLE lossless" + dot + "1920×1080", line)
    }

    @Test
    fun zeroFramebufferSizeShowsDashes() {
        val line = StatsFormatter.format(
            stats(NativeSession.STAT_FB_W to 0f, NativeSession.STAT_FB_H to 0f),
            "",
        )[3]
        assertTrue(line, line.endsWith(dot + dash + "×" + dash))
    }

    @Test
    fun fpsRoundsToTheNearestWholeNumberAndSmallBandwidthKeepsOneDecimal() {
        val lines = StatsFormatter.format(
            stats(NativeSession.STAT_FPS to 59.6f, NativeSession.STAT_BW_MBPS to 0.5f),
            "",
        )
        assertTrue(lines[0], lines[0].startsWith("60 fps"))
        assertTrue(lines[2], lines[2].endsWith("bw 0.5 Mbit/s"))
    }

    @Test
    fun decimalPointDoesNotDependOnTheDefaultLocale() {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.GERMANY)
        try {
            val lines = StatsFormatter.format(fullStats(), "")
            assertEquals("decode 3.2/7.9 ms" + dot + "present 1.1/2.0 ms", lines[1])
        } finally {
            Locale.setDefault(previous)
        }
    }
}
