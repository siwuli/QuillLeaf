package cn.siwu.reader
import org.junit.Test
import org.junit.Assert.*
class ScreenTest {
    @Test fun noHardwareOnPhone() {
        assertFalse(detectedInk("Google","Google","Pixel"))
        assertFalse(isBoox("Google","Google"))
        assertTrue(inkEnabled(InkMode.ON,false))
        assertFalse(inkEnabled(InkMode.OFF,true))
        assertTrue(inkEnabled(InkMode.AUTO,detectedInk("ONYX","BOOX","Note Air")))
        val count=PageRefresh()
        repeat(30){count.complete("$it",false,1,true){fail("unexpected EPD");false}}
        assertEquals(0,count.completed)
    }
    @Test fun completedEventsOnlyTriggerAtInterval() {
        val counter=PageRefresh()
        var calls=0
        fun page(force:Boolean=false,interval:Int=10)=counter.complete("x",true,interval,force){calls++;true}
        repeat(9){page()}
        assertEquals(0,calls)
        page()
        assertEquals(1,calls); assertEquals(0,counter.completed)
        repeat(9){page()}
        assertEquals(1,calls)
        page()
        assertEquals(2,calls)
        counter.reset(); page(force=true); assertEquals(3,calls)
        counter.reset(); repeat(10){page(interval=0)}; assertEquals(3,calls)
        for(i in listOf(1,3,5,10)) {
            counter.reset(); val start=calls
            repeat(i-1){page(interval=i)}
            assertEquals(start,calls)
            page(interval=i)
            assertEquals(start+1,calls)
        }
        counter.reset(); repeat(10){counter.complete("x",true,10,false){false}}
        assertEquals(10,counter.completed)
    }
    @Test fun deviceDataNeverExported() {
        val j=settings(org.json.JSONObject("""{"ink":true,"eink":true,"monochrome":true,"mode":"ON","interval":1,"size":23}"""))
        assertFalse(j.has("ink") || j.has("eink") || j.has("monochrome") || j.has("mode") || j.has("interval"))
        assertEquals(23,j.getInt("size"))
    }
}
