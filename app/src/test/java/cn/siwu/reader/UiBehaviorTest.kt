package cn.siwu.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class UiBehaviorTest {
    @Test fun compactAndLargeDensityStayAtFortyEightRealDp() {
        for (size in UiSize.entries) {
            assertEquals(48f, size.touch.value * size.scale, 0.001f)
        }
    }
}
