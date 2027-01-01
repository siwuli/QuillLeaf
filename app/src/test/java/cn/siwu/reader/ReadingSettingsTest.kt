package cn.siwu.reader

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ReadingSettingsTest {
    @Test fun defaultsAndPortableSettingsOnly() {
        val defaults = settings(JSONObject("""{"ink":true,"fontUrl":"https://evil/font","fontFormat":"truetype","uiSize":"LARGE","mode":"ON"}"""))
        assertEquals(0, defaults.getInt("tone"))
        assertEquals(20, defaults.getInt("size"))
        assertEquals(0, defaults.getInt("weight"))
        assertFalse(defaults.getBoolean("bold"))
        assertFalse(defaults.getBoolean("oneHand"))
        assertEquals("off", defaults.getString("hand"))
        assertFalse(defaults.getBoolean("statusBar"))
        assertFalse(defaults.getBoolean("navBar"))
        assertFalse(defaults.getBoolean("keepAwake"))
        assertEquals(0, defaults.getInt("orientation"))
        assertEquals(0, defaults.getInt("turnAnim"))
        assertTrue(defaults.getBoolean("footer"))
        assertTrue(defaults.getBoolean("pageInfo"))
        assertFalse(defaults.has("ink"))
        assertFalse(defaults.has("fontUrl"))
        assertFalse(defaults.has("fontFormat"))
        assertFalse(defaults.has("uiSize"))
        assertFalse(defaults.has("mode"))
    }

    @Test fun legacyBoldAndFontsMigrate() {
        val legacy = settings(JSONObject("""{"bold":true,"tone":2,"font":2,"size":23,"height":18,"space":0,"edge":24}"""))
        assertTrue(legacy.getBoolean("bold"))
        assertEquals(3, legacy.getInt("weight"))
        assertEquals(2, legacy.getInt("tone"))
        assertTrue(legacy.getBoolean("footer"))
        val explicit = settings(JSONObject("""{"bold":true,"weight":1}"""))
        assertEquals(1, explicit.getInt("weight"))
        assertFalse(explicit.getBoolean("bold"))
    }

    @Test fun fontIdentifierIsValidatedAndPortable() {
        assertEquals("0123456789abcdef", settings(JSONObject("""{"fontId":"0123456789abcdef"}""")).getString("fontId"))
        assertEquals("", settings(JSONObject("""{"fontId":"../../book.epub"}""")).getString("fontId"))
        assertEquals("", settings(JSONObject("""{"fontId":"0123456789ABCDEF"}""")).getString("fontId"))
        val reset = settings(JSONObject("""{"tone":4,"size":38,"fontId":"0123456789abcdef","scroll":true,"orientation":2,"keepAwake":true}"""))
            .let { settings(JSONObject()) }
        assertEquals(0, reset.getInt("tone"))
        assertEquals(20, reset.getInt("size"))
        assertEquals("", reset.getString("fontId"))
        assertFalse(reset.getBoolean("scroll"))
    }

    @Test fun deviceFieldsAreDroppedAndColorPreferencesSurviveMigration() {
        val old = JSONObject()
            .put("tone", 3).put("size", 22).put("height", 21).put("keys", true).put("reverse", true)
            .put("turnAnim", 2)
            .put("ink", true).put("eink", true).put("monochrome", true)
            .put("mode", 1).put("interval", 5).put("chapter", true).put("picture", true)
        val migrated = settings(old)
        assertEquals(3, migrated.getInt("tone"))
        assertEquals(22, migrated.getInt("size"))
        assertEquals(21, migrated.getInt("height"))
        assertTrue(migrated.getBoolean("keys"))
        assertTrue(migrated.getBoolean("reverse"))
        assertEquals(2, migrated.getInt("turnAnim"))
        for (local in listOf("ink", "eink", "monochrome", "mode", "interval", "chapter", "picture"))
            assertFalse(local, migrated.has(local))
        assertFalse(defaultMonochrome(null))
    }

    @Test fun allReadingPreferencesAreClamped() {
        val value = settings(JSONObject("""{"tone":99,"font":9,"size":200,"height":1,"space":99,"edge":2,"zone":90,"light":500,"weight":9,"orientation":99,"turnAnim":99}"""))
        assertEquals(4, value.getInt("tone"))
        assertEquals(3, value.getInt("font"))
        assertEquals(42, value.getInt("size"))
        assertEquals(10, value.getInt("height"))
        assertEquals(24, value.getInt("space"))
        assertEquals(8, value.getInt("edge"))
        assertEquals(40, value.getInt("zone"))
        assertEquals(100, value.getInt("light"))
        assertEquals(3, value.getInt("weight"))
        assertEquals(2, value.getInt("orientation"))
        assertEquals(2, value.getInt("turnAnim"))
        assertTrue(value.getBoolean("bold"))
    }

    @Test fun chapterPreviewFollowsTheClosestPreviousChapterStart() {
        val starts = listOf(0f to "风从海上来", 0.25f to "駅の向こう", 0.6f to "冬夜的信")
        assertEquals("风从海上来", chapterPreview(starts, 0f, "fallback"))
        assertEquals("风从海上来", chapterPreview(starts, 24.9f, "fallback"))
        assertEquals("駅の向こう", chapterPreview(starts, 25f, "fallback"))
        assertEquals("冬夜的信", chapterPreview(starts, 99.9f, "fallback"))
        assertEquals("当前章", chapterPreview(emptyList(), 40f, "当前章"))
        assertEquals("全书进度", chapterPreview(listOf(0f to " "), 20f, "fallback"))
    }

    @Test fun fontFormatAndSafeNames() {
        assertEquals("ttf", fontFormat(byteArrayOf(0, 1, 0, 0)))
        assertEquals("ttf", fontFormat("true".toByteArray()))
        assertEquals("otf", fontFormat("OTTO".toByteArray()))
        assertEquals("ttc", fontFormat("ttcf".toByteArray()))
        assertNull(fontFormat(byteArrayOf(1, 2, 3, 4)))
        assertNull(fontFormat(byteArrayOf(1)))
        assertEquals("my_font", safeFontDisplayName("../../my:font.ttf"))
        assertEquals("导入字体", safeFontDisplayName("  ..  "))
        assertTrue(safeFontDisplayName("x".repeat(200)).length <= 64)
        assertTrue(safeFontDisplayName("楷体\n控制").none { it.code < 32 })
    }

    @Test fun fontWhitelistIsExact() {
        val meta = FontMeta("0123456789abcdef", "测试", "0123456789abcdef.ttf", "ttf", 10, "x".repeat(64))
        assertTrue(fontAssetAllowed("fonts/0123456789abcdef.ttf", meta))
        assertFalse(fontAssetAllowed("fonts/../0123456789abcdef.ttf", meta))
        assertFalse(fontAssetAllowed("fonts/0123456789abcdef.otf", meta))
        assertFalse(fontAssetAllowed("fonts/other.ttf", meta))
        assertFalse(fontAssetAllowed("index.html", meta))
    }

    @Test fun officialFontSourcesArePinnedAndHonest() {
        assertTrue(OFFICIAL_FONTS.isNotEmpty())
        for (font in OFFICIAL_FONTS) {
            assertEquals("OFL-1.1", font.license)
            assertTrue(font.sourceUrl.startsWith("https://github.com/"))
            assertTrue(font.vendor.startsWith("lxgw/") || font.vendor.startsWith("adobe-fonts/"))
            if (font.downloadUrl != null) {
                assertTrue(font.downloadUrl.startsWith("https://github.com/"))
                assertNotNull(font.expectedBytes)
                assertNotNull(font.expectedSha256)
                assertEquals(64, font.expectedSha256!!.length)
            } else {
                assertNull(font.expectedSha256)
            }
        }
        val wenkai = OFFICIAL_FONTS.first { it.key == "lxgw-wenkai" }
        assertEquals(25_928_940L, wenkai.expectedBytes)
        assertEquals("2d73eea94ad808999d90c0000c239a84a33b09d4bc6ab6c5b8bbf1eda8a7fc8b", wenkai.expectedSha256)
    }

    @Test fun uiDensityIsIndependentAndStandardIsCompact() {
        assertEquals(listOf("紧凑", "标准", "大"), UiSize.entries.map { it.label })
        assertTrue(UiSize.COMPACT.scale < UiSize.STANDARD.scale)
        assertTrue(UiSize.STANDARD.scale < 1f)
        assertTrue(UiSize.STANDARD.scale < UiSize.LARGE.scale)
        assertEquals(UiSize.STANDARD, UiSize.entries.getOrElse(1) { UiSize.STANDARD })
        assertEquals("24.7 MB", formatBytes(25_928_940L))
        assertEquals("1 KB", formatBytes(1024L))
    }
}
