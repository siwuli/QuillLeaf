package cn.siwu.reader

import org.junit.Assert.*
import org.junit.Test

class KeyRoutingTest {
    private val device = KeyStroke(0, 0, 10, 20)
    private fun route(code: Int, scan: Int = 0, dpad: Boolean = true, volume: Boolean = false,
                      enabled: Boolean = true, invert: Boolean = false, learned: Map<KeyStroke, NavAction> = emptyMap()) =
        routeKey(KeyStroke(code, scan, 10, 20), dpad, volume, enabled, invert, learned)

    @Test fun standardPageAndDpadMappings() {
        assertEquals(KeyDecision(true, false), route(92)) // PAGE_UP
        assertEquals(KeyDecision(true, true), route(93))  // PAGE_DOWN
        assertEquals(KeyDecision(true, false), route(21)) // DPAD_LEFT
        assertEquals(KeyDecision(true, true), route(22))  // DPAD_RIGHT
        assertFalse(route(21, dpad = false).handled)      // scrolling keeps DPAD
        assertFalse(route(22, dpad = false).handled)
        assertFalse(route(19).handled)                    // DPAD_UP is not a page key
        assertFalse(route(20).handled)
        assertEquals(KeyDecision(true, true), route(92, invert = true))
        assertFalse(route(66).handled)                    // Enter
        assertFalse(route(4).handled)                     // Back
    }

    @Test fun volumeIsExplicitAndInvertible() {
        assertFalse(route(24, volume = false).handled)
        assertFalse(route(25, volume = false).handled)
        assertEquals(KeyDecision(true, false), route(24, volume = true))
        assertEquals(KeyDecision(true, true), route(25, volume = true))
        assertEquals(KeyDecision(true, true), route(24, volume = true, invert = true))
        assertEquals(KeyDecision(true, false), route(25, volume = true, invert = true))
        assertEquals(true, volumeFlipEffective(-1, recognizedEreader = true, legacyKeys = false))
        assertEquals(false, volumeFlipEffective(-1, recognizedEreader = false, legacyKeys = false))
        assertEquals(true, volumeFlipEffective(-1, recognizedEreader = false, legacyKeys = true))
        assertEquals(false, volumeFlipEffective(0, recognizedEreader = true, legacyKeys = true))
        assertEquals(true, volumeFlipEffective(1, recognizedEreader = false, legacyKeys = false))
        assertFalse(route(24, volume = true, enabled = false).handled) // master gate wins
        assertFalse(route(92, enabled = false).handled)
    }

    @Test fun physicalPressIsDeduplicatedUntilMatchingRelease() {
        val tracker = KeyPressTracker()
        val press = PhysicalPress(7, 93, 120)
        assertFalse(tracker.isDown(press))
        assertTrue(tracker.markDown(press))
        assertFalse(tracker.markDown(press)) // repeated DOWN (even repeatCount=0)
        assertTrue(tracker.isDown(press))
        assertFalse(tracker.release(PhysicalPress(8, 93, 120)))
        assertFalse(tracker.release(PhysicalPress(7, 93, 121)))
        assertTrue(tracker.isDown(press))
        assertTrue(tracker.release(press))
        assertFalse(tracker.isDown(press))
        tracker.markDown(press)
        tracker.clear()
        assertFalse(tracker.isDown(press))
    }

    @Test fun learnedKeysUseScanCodeVendorAndProductAndCanBeInverted() {
        val vendor = KeyStroke(301, 140, 7, 9)
        val learned = mapOf(vendor to NavAction.PREV)
        assertTrue(routeKey(vendor, true, false, true, false, learned).let { it.handled && it.forward == false })
        assertFalse(routeKey(vendor.copy(vendorId = 8), true, false, true, false, learned).handled)
        assertFalse(routeKey(vendor.copy(keyCode = 302), true, false, true, false, learned).handled)
        assertTrue(routeKey(vendor, true, false, true, true, learned).let { it.handled && it.forward == true })
        val noKeyCode = KeyStroke(0, 999, 1, 2)
        assertTrue(routeKey(noKeyCode, true, false, true, false, mapOf(noKeyCode to NavAction.NEXT)).forward == true)
        assertFalse(route(301, scan = 140).handled)
    }

    @Test fun reservedAndTypingKeysCannotBeLearnedOrRouted() {
        for (code in listOf(26, 3, 4, 82, 84, 219, 231, 85, 87, 88, 89, 90, 66, 62, 67, 92, 93, 24, 25, 29, 54, 7)) {
            assertFalse("reserved $code", isLearnableKey(code, 120))
        }
        assertTrue(isLearnableKey(0, 999))   // vendor unknown key with scan code
        assertFalse(isLearnableKey(0, 0))
        assertTrue(isLearnableKey(301, 140))
        assertTrue(isLearnableKey(19, 115))  // DPAD_UP can be learned for a custom remote
        assertTrue(isLearnableKey(131, 0))   // F1
        assertFalse(route(301, scan = 140).handled)
    }
}
