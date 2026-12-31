package cn.siwu.reader

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class InteractionTest {
    @Test fun staleCallbacksAndDraft() {
        val s=ReaderInteraction("fixture")
        fun event(epoch:Int,seq:Int,phase:String) = JSONObject().put("session","fixture")
            .put("phase",phase).put("epoch",epoch).put("seq",seq)
            .put("href","epubcfi(/6/2)").put("text","跨段选文")
        assertTrue(s.accept(event(2,1,"selecting")))
        assertTrue(s.busy)
        assertTrue(s.accept(event(2,2,"selection")))
        assertFalse(s.accept(event(1,3,"idle")))
        assertFalse(s.accept(event(2,1,"idle")))
        assertFalse(s.accept(event(2,3,"idle").put("session","old")))
        s.note(JSONObject().put("note","待保存"))
        assertFalse(s.accept(event(3,4,"idle")))
        assertTrue(s.busy)
        s.reset()
        assertFalse(s.busy)
    }
    @Test fun boundsAndIdentity() {
        assertNotEquals(markId("b","c",true),markId("b","c",false))
        for (y in listOf(0.0,.4,.99)) {
            val at=toolOffset(360,578,336,96,32,JSONObject().put("top",y).put("bottom",y+.01).put("x",1))
            assertTrue(at.y in 0..482 && at.x in 0..24)
        }
    }
}
