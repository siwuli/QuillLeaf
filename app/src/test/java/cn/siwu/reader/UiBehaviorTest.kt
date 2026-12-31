package cn.siwu.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class UiBehaviorTest {
    @Test fun compactAndLargeDensityStayAtFortyEightRealDp() {
        for (size in UiSize.entries) {
            assertEquals(48f, size.touch.value * size.scale, 0.001f)
        }
    }

    @Test fun libraryColumnsUseThreeAtPhoneWidthAndDropToTwoForLargeType() {
        assertEquals(3, libraryColumns(360f, UiSize.STANDARD, 1f))
        assertEquals(3, libraryColumns(390f, UiSize.STANDARD, 1f))
        assertEquals(2, libraryColumns(360f, UiSize.LARGE, 1f))
        assertEquals(2, libraryColumns(390f, UiSize.STANDARD, 1.3f))
        assertEquals(4, libraryColumns(640f, UiSize.STANDARD, 1f))
    }
}
