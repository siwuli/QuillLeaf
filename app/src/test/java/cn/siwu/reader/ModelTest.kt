package cn.siwu.reader

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ModelTest {
    @Test fun volumes() {
        val books=listOf("10","2.5","2","null").mapIndexed { i,n ->
            Book(JSONObject("""{"id":$i,"metadata":{"seriesName":"雪","seriesNumber":$n,"tags":["轻小说"]},"shelves":[{"name":"喜欢"}]}"""))
        }
        assertEquals(listOf("卷 2","卷 2.5","卷 10",""),books.sortedWith(volumeOrder).map { it.volume })
        assertTrue(books.all { it.matches("喜欢") && it.matches("轻小说") })
    }
    @Test fun conflicts() {
        val base=Position("a","",80.0,"1")
        val local=Position("b","",10.0,"2")
        assertEquals(Decision.SEND,decide(base,local,base))
        assertEquals(Decision.CONFLICT,decide(base,local,base.copy(time="3")))
        assertEquals(Decision.ACK,decide(base,local,local.copy(time="4")))
        assertEquals(Decision.PULL,decide(base,null,local))
        assertEquals(10.0,local.payload(1,3).getJSONObject("fileProgress").getDouble("progressPercent"),0.0)
    }
    @Test fun serverReturnsRoundedTenths() {
        val sent=Position("epubcfi(/6/4!/4/2)","c1.xhtml",39.18391590521379)
        assertEquals(Decision.ACK,decide(Position(),sent,sent.copy(percent=39.2)))
        assertEquals(Decision.CONFLICT,decide(Position(),sent,sent.copy(cfi="epubcfi(/6/4!/4/4)",percent=39.2)))
    }
    @Test fun hostBoundary() {
        listOf("http://example.org","https://u:p@example.org","https://example.org?x").forEach {
            assertTrue(runCatching { endpoint(it,false) }.isFailure)
        }
    }
}
