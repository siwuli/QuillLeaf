package cn.siwu.reader

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsFontTest {
    @Test fun defaultsAreCompletePortableAndDoNotContainUiOrProgress() {
        val d = settings(JSONObject())
        assertEquals(0, d.getInt("tone"))
        assertEquals(0, d.getInt("font"))
        assertEquals(20, d.getInt("size"))
        assertEquals(18, d.getInt("height"))
        assertEquals(0, d.getInt("space"))
        assertEquals(20, d.getInt("edge"))
        assertEquals(30, d.getInt("zone"))
        assertEquals(-1, d.getInt("light"))
        assertEquals(0, d.getInt("weight"))
        assertFalse(d.getBoolean("bold"))
        assertEquals(0, d.getInt("orientation"))
        assertEquals("", d.getString("fontId"))
        assertEquals("off", d.getString("hand"))
        assertTrue(d.getBoolean("topBar"))
        assertTrue(d.getBoolean("footer"))
        assertTrue(d.getBoolean("pageInfo"))
        assertTrue(d.getBoolean("clock"))
        assertTrue(d.getBoolean("battery"))
        for (key in listOf("scroll", "vertical", "keys", "reverse", "oneHand", "statusBar", "navBar", "keepAwake"))
            assertFalse(key, d.getBoolean(key))
        for (forbidden in listOf("ink", "fontUrl", "fontFormat", "uiSize", "book", "cfi", "anchor"))
            assertFalse(forbidden, d.has(forbidden))
        assertEquals(setOf("tone", "font", "size", "height", "space", "edge", "topMargin", "bottomMargin", "zone", "light", "weight", "bold",
            "orientation", "turnAnim", "scroll", "vertical", "keys", "reverse", "oneHand", "hand", "statusBar", "navBar", "keepAwake",
            "topBar", "footer", "pageInfo", "clock", "battery", "fontId"), d.keys().asSequence().toSet())
    }

    @Test fun legacyBoldAndThemeMigrateWithoutLosingMeaning() {
        val legacy = settings(JSONObject().put("bold", true).put("tone", 2).put("height", 0))
        assertTrue(legacy.getBoolean("bold"))
        assertEquals(3, legacy.getInt("weight"))
        assertEquals(2, legacy.getInt("tone"))
        assertEquals("old height is clamped to original-book spacing", 10, legacy.getInt("height"))

        val explicitWeight = settings(JSONObject().put("weight", 1).put("bold", true))
        assertEquals(1, explicitWeight.getInt("weight"))
        assertFalse(explicitWeight.getBoolean("bold"))
    }

    @Test fun readerInfoBarsDefaultOnAndCanBeDisabledIndependently() {
        val defaults = settings(JSONObject())
        assertTrue(defaults.getBoolean("topBar"))
        assertTrue(defaults.getBoolean("footer"))
        assertTrue(defaults.getBoolean("pageInfo"))
        assertTrue(defaults.getBoolean("clock"))
        assertTrue(defaults.getBoolean("battery"))

        val old = settings(JSONObject().put("footer", false).put("pageInfo", false))
        assertTrue(old.getBoolean("topBar"))
        assertFalse(old.getBoolean("footer"))
        assertFalse(old.getBoolean("pageInfo"))
        assertTrue(old.getBoolean("clock"))
        assertTrue(old.getBoolean("battery"))

        val off = settings(JSONObject().put("topBar", false).put("footer", false)
            .put("pageInfo", false).put("clock", false).put("battery", false))
        for (key in listOf("topBar", "footer", "pageInfo", "clock", "battery"))
            assertFalse(key, off.getBoolean(key))
    }

    @Test fun synchronizedFontIdentifierIsValidatedAndDeviceFieldsAreDropped() {
        val valid = settings(JSONObject().put("fontId", "a4aed9985a5916fb").put("font", 9).put("tone", 8)
            .put("fontUrl", "https://reader.invalid/fonts/a4aed9985a5916fb.ttf").put("ink", true))
        assertEquals("a4aed9985a5916fb", valid.getString("fontId"))
        assertEquals(3, valid.getInt("font"))
        assertEquals(4, valid.getInt("tone"))
        assertFalse(valid.has("fontUrl"))
        assertFalse(valid.has("ink"))

        val bad = settings(JSONObject().put("fontId", "../a4aed9985a5916fb.ttf").put("fontUrl", "file:///etc/passwd"))
        assertEquals("", bad.getString("fontId"))
        assertFalse(bad.has("fontUrl"))
    }

    @Test fun newBookOptionsRoundTripAndCanBeReset() {
        val c = settings(JSONObject().put("oneHand", true).put("statusBar", true).put("navBar", true)
            .put("orientation", 2).put("keepAwake", true).put("footer", false).put("pageInfo", false)
            .put("weight", 2).put("scroll", true).put("light", 55).put("tone", 4))
        assertTrue(c.getBoolean("oneHand"))
        assertEquals(2, c.getInt("orientation"))
        assertEquals(2, c.getInt("weight"))
        assertFalse(c.getBoolean("bold"))
        assertTrue(c.getBoolean("scroll"))
        assertEquals(55, c.getInt("light"))
        assertEquals(4, c.getInt("tone"))
        val reset = settings(JSONObject())
        assertFalse(reset.getBoolean("oneHand"))
        assertEquals(0, reset.getInt("orientation"))
        assertTrue(reset.getBoolean("footer"))
    }

    @Test fun oneHandModeMigratesExplicitlyAndRoundTrips() {
        val legacyOn = settings(JSONObject().put("oneHand", true))
        assertTrue(legacyOn.getBoolean("oneHand"))
        assertEquals("right", legacyOn.getString("hand"))

        val legacyOff = settings(JSONObject().put("oneHand", false))
        assertFalse(legacyOff.getBoolean("oneHand"))
        assertEquals("off", legacyOff.getString("hand"))

        val left = settings(JSONObject().put("hand", "left").put("oneHand", false))
        assertTrue(left.getBoolean("oneHand"))
        assertEquals("left", left.getString("hand"))

        val invalid = settings(JSONObject().put("hand", "both").put("oneHand", true))
        assertTrue(invalid.getBoolean("oneHand"))
        assertEquals("right", invalid.getString("hand"))

        val reset = settings(JSONObject())
        assertFalse(reset.getBoolean("oneHand"))
        assertEquals("off", reset.getString("hand"))
    }

    @Test fun themeOrderMatchesTheFiveNamedThemesAndLegacyCodesStayStable() {
        assertEquals(listOf(0, 1, 3, 2, 4), THEME_ORDER)
        assertEquals(listOf("浅色", "暖色", "护眼", "深色", "纯黑"), THEME_ORDER.map(::themeName))
        assertEquals("夜间 from 0.2 keeps its old code", "深色", themeName(2))
        assertEquals(listOf("常规", "中等", "半粗", "加粗"), (0..3).map(::weightName))
        assertEquals(listOf("跟随系统", "竖屏", "横屏"), (0..2).map(::orientationName))
        assertEquals(listOf("关闭", "右手", "左手"), listOf("off", "right", "left").map(::handName))
    }

    @Test fun animationCodesNameThreeDistinctModes() {
        assertEquals(listOf("无动画", "覆盖", "滑动"), TURN_ANIMATION_NAMES)
        assertEquals("无动画", turnAnimationName(0))
        assertEquals("覆盖", turnAnimationName(1))
        assertEquals("滑动", turnAnimationName(2))
        assertEquals("无动画", turnAnimationName(99))
    }

    @Test fun uiDensityIsIndependentAndDefaultsToCompactStandard() {
        assertTrue(UiSize.COMPACT.scale < UiSize.STANDARD.scale)
        assertTrue(UiSize.STANDARD.scale < UiSize.LARGE.scale)
        assertTrue(UiSize.STANDARD.scale < 1f)
        assertEquals(listOf("紧凑", "标准", "大"), UiSize.entries.map { it.label })
        assertEquals(UiSize.STANDARD, UiSize.entries.getOrElse(1) { UiSize.STANDARD })
    }

    @Test fun fontFormatAcceptsTtfAndOtfAndRejectsUnsafeOrUnknownFiles() {
        assertEquals("ttf", fontFormat(byteArrayOf(0, 1, 0, 0)))
        assertEquals("ttf", fontFormat("true".toByteArray()))
        assertEquals("otf", fontFormat("OTTO".toByteArray()))
        assertEquals("ttc", fontFormat("ttcf".toByteArray()))
        assertNull(fontFormat("EPUB".toByteArray()))
        assertNull(fontFormat(byteArrayOf(0, 1, 0)))
    }

    @Test fun fontNamesAndIdsAreSafeForAppPrivateStorage() {
        assertEquals("a4aed9985a5916fb", fontIdFor("A4AED9985A5916FBBBBB"))
        assertEquals("passwd", safeFontDisplayName("../../etc/passwd.ttf"))
        assertEquals("name", safeFontDisplayName("evil/name.otf"))
        assertEquals("name", safeFontDisplayName("evil\\name.otf"))
        assertEquals("导入字体", safeFontDisplayName(" .. "))
        assertTrue(safeFontDisplayName("x".repeat(200)).length <= 64)
    }

    @Test fun webViewFontWhitelistOnlyAllowsTheExactRegisteredPath() {
        val meta = FontMeta("a4aed9985a5916fb", "测试字体", "a4aed9985a5916fb.ttf", "ttf", 10, "a".repeat(64))
        assertTrue(fontAssetAllowed("fonts/a4aed9985a5916fb.ttf", meta))
        assertFalse(fontAssetAllowed("fonts/../a4aed9985a5916fb.ttf", meta))
        assertFalse(fontAssetAllowed("fonts/a4aed9985a5916fb.otf", meta))
        assertFalse(fontAssetAllowed("files/a4aed9985a5916fb.ttf", meta))
        assertFalse(fontAssetAllowed("fonts/a4aed9985a5916fb.ttf", meta.copy(id = "bad")))
        assertFalse(fontAssetAllowed("fonts/a4aed9985a5916fb.ttf", null))
    }

    @Test fun officialFontCatalogLinksAreHttpsOfficialAndOnlyVerifiedDirectDownloadIsPresent() {
        assertEquals(3, OFFICIAL_FONTS.size)
        for (font in OFFICIAL_FONTS) {
            assertTrue(font.sourceUrl.startsWith("https://github.com/"))
            assertEquals("OFL-1.1", font.license)
            assertTrue(font.hint.contains("MB"))
        }
        val direct = OFFICIAL_FONTS.filter { it.downloadUrl != null }
        assertEquals(listOf("lxgw-wenkai"), direct.map { it.key })
        val lxgw = direct.single()
        assertTrue(lxgw.downloadUrl!!.startsWith("https://github.com/lxgw/LxgwWenKai/releases/download/"))
        assertEquals("2d73eea94ad808999d90c0000c239a84a33b09d4bc6ab6c5b8bbf1eda8a7fc8b", lxgw.expectedSha256)
        assertEquals(25_928_940L, lxgw.expectedBytes)
        for (font in OFFICIAL_FONTS.filter { it.downloadUrl == null }) assertNull(font.expectedBytes)
        assertTrue(OFFICIAL_FONTS.filter { it.downloadUrl == null }.all { it.key.startsWith("source-han-") })
    }

    @Test fun officialFontPreviewOnlyMatchesAnInstalledFont() {
        val wenkai = OFFICIAL_FONTS.first { it.key == "lxgw-wenkai" }
        val sourceHan = OFFICIAL_FONTS.first { it.key == "source-han-serif" }
        val downloaded = FontMeta(
            "a4aed9985a5916fb", "霞鹜文楷 Regular", "a4aed9985a5916fb.ttf", "ttf", 10,
            "b".repeat(64), "download:lxgw-wenkai"
        )
        val imported = FontMeta(
            "a4aed9985a5916fb", "霞鹜文楷 Regular", "a4aed9985a5916fb.ttf", "ttf", 10,
            wenkai.expectedSha256!!, "import"
        )
        val unrelated = FontMeta(
            "0123456789abcdef", "其他字体", "0123456789abcdef.ttf", "ttf", 10,
            "c".repeat(64), "import"
        )

        assertNull(officialFontInstalled(wenkai, emptyList()))
        assertEquals(downloaded, officialFontInstalled(wenkai, listOf(downloaded)))
        assertEquals(imported, officialFontInstalled(wenkai, listOf(imported)))
        assertNull(officialFontInstalled(wenkai, listOf(unrelated)))
        assertNull(officialFontInstalled(sourceHan, listOf(unrelated, downloaded)))
    }
}
