package cn.siwu.reader

import org.junit.Assert.*
import org.junit.Test

class StaticPageTest {
    @Test fun autoOnlyForVerifiedModel() {
        assertTrue(useStaticPages(PageMode.AUTO, IFLYTEK_R3_PROFILE))
        assertFalse(useStaticPages(PageMode.AUTO, BOOX_PROFILE))
        assertFalse(useStaticPages(PageMode.AUTO, UNKNOWN_PROFILE))
        assertFalse(useStaticPages(PageMode.NORMAL, IFLYTEK_R3_PROFILE))
        assertTrue(useStaticPages(PageMode.STATIC, UNKNOWN_PROFILE))
    }
    @Test fun noPortableOverride() {
        val source = org.json.JSONObject().put("fastPages",true).put("turnTrace",true).put("scanPictures",true)
        assertFalse(settings(source).has("fastPages"))
        assertFalse(settings(source).has("turnTrace"))
        assertFalse(settings(source).has("scanPictures"))
    }
}
