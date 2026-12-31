package cn.siwu.reader

import org.junit.Assert.*
import org.junit.Test

class ShelfTest {
    @Test fun volumes() {
        assertTrue(containsVolume("第01卷","1".toBigDecimal()))
        assertTrue(containsVolume("夜间 · 1.5","1.50".toBigDecimal()))
        assertFalse(containsVolume("第11卷","1".toBigDecimal()))
        assertFalse(containsVolume("第1.5卷","1".toBigDecimal()))
        assertFalse(containsVolume("番外","1".toBigDecimal()))
    }
    @Test fun transferStates() {
        assertTrue("排队中".downloading())
        assertTrue("等待重试".downloading())
        assertFalse("继续下载".downloading())
        assertFalse("已下载".downloading())
    }
}