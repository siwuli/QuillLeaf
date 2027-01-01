package cn.siwu.reader

import org.junit.Assert.*
import org.junit.Test

class TurnTimingTest {
    @Test fun boundedNumericOnlyTrace() {
        val trace = TurnTimings()
        val first = trace.key(10, 15, 18)
        first.js = 21
        first.finish = 27
        first.visual = 36
        first.draw = 37
        assertTrue(first.line().contains("D5 R8 J11 E17 V26 P27"))
        repeat(12) { trace.key(300L, 302L, 303L) }
        assertNull(trace.find(first.id))
        assertEquals(12, trace.report().lines().count { it.startsWith("KN") })
        val tap = trace.touch(-1, 40, 41)
        assertTrue(tap.line().contains("D1 R- J-"))
        trace.clear()
        assertNull(trace.find(tap.id))
    }

    @Test fun cacheAndSoftwareDrawFieldsAreSeparateAndBounded() {
        val trace = TurnTimings()
        val row = trace.key(100, 102, 103)
        row.cacheHit = 1
        row.prepareMs = 4
        row.generation = 7
        row.cfiMs = 0
        row.cfiPrepared = true
        row.commitMs = 1
        row.visual = 125
        row.draw = 130
        row.callbackDraw = 131
        assertTrue(row.line().contains("V25 P30"))
        assertTrue(row.line().contains("C1 B4 I0 M1 Y7 X31"))
        assertFalse(row.line().contains("epubcfi"))
        repeat(12) { trace.input(KeyTrace(true, 0, 200L, 201L, 202L, 203L, false, false, true)) }
        assertTrue(trace.report().lines().count { it.startsWith("I KD") } == 12)
    }

    @Test fun keyTraceCarriesNoRawKeyIdentity() {
        val trace = TurnTimings()
        val event = KeyTrace(true, 2, 100, 104, 105, 106, true, true, false)
        assertTrue(event.line().contains("I KD r2 C4 H5 E6 h1 a1 o0"))
        repeat(12) { trace.input(event) }
        trace.input(event.copy(down = false, repeat = 0))
        val report = trace.report()
        assertEquals(12, report.lines().count { it.startsWith("I K") })
        assertFalse(report.contains("keyCode"))
        assertFalse(report.contains("scanCode"))
    }
}
