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
}
