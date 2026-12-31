package cn.siwu.reader

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ViewportTest {
    @Test fun physicalGuttersAndIndependentBars() {
        val layout = ReaderLayout.from(settings(JSONObject()), 3f, 39)
        assertEquals(60, layout.edge)
        assertEquals(21, layout.safe(0, 0))
        assertEquals(101, layout.safe(80, 72))
        assertEquals(1734, layout.available(1920,21,21,true,true))
        assertEquals(1782, layout.available(1920,21,21,false,true))
        assertEquals(1830, layout.available(1920,21,21,false,false))
    }
    @Test fun legacyEdgeAndLargeType() {
        val old = settings(JSONObject().put("edge",24))
        val layout = ReaderLayout.from(old, 2f, 53)
        assertEquals(48,layout.edge)
        assertEquals(57,layout.bar)
        assertEquals(16,layout.before)
        val value = settings(old.put("topMargin",-1).put("bottomMargin",70))
        assertEquals(0,value.getInt("topMargin"))
        assertEquals(36,value.getInt("bottomMargin"))
    }
}
