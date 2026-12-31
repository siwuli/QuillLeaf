package cn.siwu.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class ReaderLayoutTest {
    @Test fun pageLabelUsesRealPageAndWholeBookPercentage() {
        assertEquals("1 / 7 · 71.5%", readerPageLabel("1 / 7", 71.5))
        assertEquals("71.5%", readerPageLabel("", 71.5))
        assertEquals("3 / 12 · 0.0%", readerPageLabel(" 3 / 12 ", 0.0))
    }

    @Test fun batteryPercentRoundsAndClampsRealSystemValues() {
        assertEquals(50, batteryPercent(50, 100))
        assertEquals(33, batteryPercent(1, 3))
        assertEquals(67, batteryPercent(2, 3))
        assertEquals(100, batteryPercent(200, 100))
        assertEquals(0, batteryPercent(-1, 100))
        assertEquals(0, batteryPercent(50, 0))
    }

    @Test fun roundedCornersOnlyConsumeSpaceWhenContentEntersTheArc() {
        assertEquals(0f, cornerClearancePx(0f, 24f), 0.001f)
        assertEquals(0f, cornerClearancePx(60f, 60f), 0.001f)
        assertEquals(0f, cornerClearancePx(60f, 80f), 0.001f)
        assertEquals(12f, cornerClearancePx(60f, 24f), 0.001f)
        assertEquals(30f, cornerClearancePx(30f, 0f), 0.001f)
    }
}
