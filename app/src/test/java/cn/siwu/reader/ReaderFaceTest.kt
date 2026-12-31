package cn.siwu.reader

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class ReaderFaceTest {
    @Test fun sharedGenericFallbackCannotCollapseTheChineseChoices() {
        // Simulate an OEM mapping every generic family to the same file.
        val generic = { _: Int -> "OEM-default" }
        fun effective(slot: Int): String {
            val legacy = settings(JSONObject().put("font", slot))
            val migrated = settings(JSONObject(legacy.toString()))
            assertEquals(slot, migrated.getInt("font"))
            val route = readerFontConfig(migrated, null)
            assertFalse(migrated.has("fontUrl"))
            return route.optString("fontUrl").ifEmpty { generic(slot) }
        }
        assertEquals(effective(0), effective(3))
        assertNotEquals(effective(1), effective(2))
        for (slot in listOf(1, 2)) {
            val face = ReaderFace.at(slot)
            assertEquals("https://reader.invalid/" + face.asset, effective(slot))
            assertEquals(face, ReaderFace.forAsset(requireNotNull(face.asset)))
        }
    }

    @Test fun customWinsAndMissingFilesUseStoredSlot() {
        val id = "123456abcdef7890"
        val cfg = settings(JSONObject().put("font", 1).put("fontId", id))
        val meta = FontMeta(id, "Test", "$id.ttf", "ttf", 99L, "")
        val custom = readerFontConfig(cfg, meta)
        assertEquals("https://reader.invalid/fonts/$id.ttf", custom.str("fontUrl"))
        assertEquals("truetype", custom.str("fontFormat"))
        for (bad in listOf(null, meta.copy(file = "../unregistered.ttf"), meta.copy(id = id.reversed()))) {
            assertTrue(readerFontConfig(cfg, bad).str("fontUrl").endsWith(ReaderFace.SONG.asset!!))
        }
        assertEquals(id, cfg.str("fontId"))
        assertFalse(cfg.has("fontUrl"))
    }

    @Test fun exactRoutesOnly() {
        val face = ReaderFace.SONG.asset!!
        for (path in listOf("../$face", "$face?bad", "typefaces/OFL.txt", "typefaces/unknown.otf", "")) {
            assertNull(ReaderFace.forAsset(path))
        }
        val cfg = JSONObject().put("font", 0).put("fontUrl", "https://invalid").put("fontFormat", "x")
        assertFalse(readerFontConfig(cfg, null).has("fontUrl"))
        assertEquals(ReaderFace.ORIGINAL, ReaderFace.at(-1))
    }

    @Test fun fullUnmodifiedFontsAndLicenseAreBundled() {
        val dir = File("src/main/assets/typefaces")
        val notice = dir.resolve("NOTICE.txt").readText()
        assertTrue(dir.resolve("OFL.txt").readText().contains("SIL OPEN FONT LICENSE Version 1.1"))
        for (face in listOf(ReaderFace.SONG, ReaderFace.HEI)) {
            val file = File("src/main/assets", face.asset!!)
            assertTrue(file.length() > 16_000_000)
            val sha = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
            assertTrue(notice.contains(sha))
        }
    }
}