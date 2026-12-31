package cn.siwu.reader

import org.junit.Assert.*
import org.junit.Test

class EinkProfileTest {
    @Test fun r3RequiresTheExactQidianFamilyTuple() {
        val r3 = detectProfile("iflytek", "iflytek", "iflytek ebook r3", "xf-r3", "xf-r3")
        assertEquals("iflytek_r3", r3.id)
        assertTrue(r3.eink)
        assertEquals(true, r3.color)
        assertEquals(Capability.IFLYTEK_R3, r3.adapter)
        assertTrue(isIflytekR3(" iFlytek ", "IFLYTEK EBOOK R3", "XF-R3", "xf-r3"))
        // No brand-wide, marketing-model, resolution, or partial-tuple inference.
        assertFalse(detectProfile("iflytek", "iflytek", "XF-DX-J307E", "xf-dx-j307e", "xf-dx-j307e").eink)
        assertFalse(detectProfile("iflytek", "iflytek", "iflytek ebook r3", "other", "xf-r3").eink)
        assertFalse(detectProfile("iflytek", "qidian", "iflytek ebook r3", "xf-r3", "").eink)
        assertFalse(detectProfile("other", "iflytek", "iflytek ebook r3", "xf-r3", "xf-r3").eink)
        assertFalse(detectProfile("iflytek", "iflytek", "AInote", "rk30board", "rk30board").eink)
        assertFalse(detectedInk("iflytek", "iflytek", "iflytek ebook r3"))
    }

    @Test fun knownFamiliesStayNarrowAndBooxPathIsPreserved() {
        val boox = detectProfile("ONYX", "BOOX", "Note Air")
        assertEquals("boox", boox.id)
        assertEquals(Capability.BOOX, boox.adapter)
        assertTrue(boox.eink)
        assertEquals("boox", detectProfile("qualcomm", "onyx", "palma").id)
        assertTrue(detectProfile("Boyue", "Boyue", "T61D").eink)
        assertTrue(detectProfile("Hisense", "Hisense", "HISENSE A9").eink)
        assertFalse(detectProfile("Hisense", "Hisense", "HLJ-BD60").eink)
        assertFalse(detectProfile("Google", "Google", "Pixel 9", "tegu", "tegu").eink)
        assertFalse(detectProfile("Samsung", "Samsung", "SM-S928B").eink)
    }

    @Test fun effectiveEinkAndColorAreIndependentAxes() {
        assertTrue(inkEnabled(InkMode.AUTO, true))
        assertTrue(inkEnabled(InkMode.ON, false))
        assertFalse(inkEnabled(InkMode.OFF, true))
        assertFalse(inkEnabled(InkMode.AUTO, false))
        // Default monochrome preference is explicit-off; an e-ink profile only
        // enables performance behavior, never a specific color presentation.
        assertFalse(defaultMonochrome(null))
        assertTrue(defaultMonochrome(true))
        assertFalse(defaultMonochrome(false))
    }

    @Test fun refreshAdapterBooleanFalseIsFailure() {
        assertFalse(refreshCallSucceeded(false))
        assertTrue(refreshCallSucceeded(null))
        assertTrue(refreshCallSucceeded(Unit))
        assertTrue(refreshCallSucceeded(true))
    }
}
