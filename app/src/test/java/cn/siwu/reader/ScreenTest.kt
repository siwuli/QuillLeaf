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
    }
    @Test fun completedDistinctPagesOnly() {
        val counter=PageRefresh()
        var calls=0
        fun page(n:Int,force:Boolean=false,interval:Int=5)=counter.complete("$n",true,interval,force){calls++;true}
        repeat(5){page(it);page(it)}
        assertEquals(1,calls)
        page(6,true);repeat(4){page(7+it)}
        assertEquals(2,calls)
        counter.reset();page(12);page(13,true,0)
        assertEquals(2,calls)
        for(i in listOf(1,3,5,10)) {
            counter.reset();val start=calls
            repeat(i){page(40*i+it,false,i)}
            assertEquals(start+1,calls)
        }
    }
    @Test fun deviceDataNeverExported() {
        val j=settings(org.json.JSONObject("""{"ink":true,"mode":"ON","interval":1,"size":23}"""))
        assertFalse(j.has("ink") || j.has("mode") || j.has("interval"))
        assertEquals(23,j.getInt("size"))
    }
}
