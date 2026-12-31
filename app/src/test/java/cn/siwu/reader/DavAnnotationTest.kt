package cn.siwu.reader

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Loopback only. No credential vault, no device, no production endpoint. */
class DavAnnotationTest {
    @Test fun staleConditionalWritesMustRefetchAndNotResurrect() {
        var cloud=""
        var n=0
        fun etag()="\"rev-$n\""
        val http=HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        http.createContext("/test.json") { e ->
            val body=e.requestBody.bufferedReader().use { it.readText() }
            val match=if (n==0) e.requestHeaders.getFirst("If-None-Match")=="*"
                else e.requestHeaders.getFirst("If-Match")==etag()
            if (e.requestMethod=="GET") {
                val bytes=cloud.toByteArray()
                e.responseHeaders.add("ETag",etag())
                e.sendResponseHeaders(200,bytes.size.toLong())
                e.responseBody.use { it.write(bytes) }
            } else if(match) {
                n++
                cloud=body
                e.responseHeaders.add("ETag",etag())
                e.sendResponseHeaders(204,-1)
            } else e.sendResponseHeaders(412,-1)
            e.close()
        }
        http.start()
        try {
            val url="http://127.0.0.1:${http.address.port}/test.json"
            val key="12_17"
            val a=AnnotationHistory
            val mark=JSONObject().put("href","epubcfi(/6/4!/4,/2:3,/2:9)").put("highlight",true)
                .put("quote","只留在本机").put("note","不予上传").put("name","摘要")
            val state=a.edit(key,emptyList(),mark,false,"a",5)
            fun send(rows:List<JSONObject>,tag:String?):String {
                val snapshot=JSONObject()
                a.write(snapshot,rows,false)
                return putDavSnapshot(url,"fixture",snapshot,tag)
            }
            val first=send(state,null)
            assertTrue(first.isNotBlank())
            assertFalse(cloud.contains("只留在本机"))
            assertFalse(cloud.contains("不予上传"))
            assertEquals(412,assertThrows(Failure::class.java){send(state,null)}.code)
            send(a.edit(key,state,state.single(),true,"b",2),first)
            assertEquals(412,assertThrows(Failure::class.java){send(state,first)}.code)
            val req=connect(url,"GET",null)
            try {
                val merged=a.combine(key,a.read(key,req.json()),state)
                assertTrue(a.visible(merged).isEmpty())
                send(merged,req.getHeaderField("ETag"))
            } finally { req.disconnect() }
            assertTrue(a.visible(a.read(key,JSONObject(cloud))).isEmpty())
            assertThrows(IllegalArgumentException::class.java){send(state,"W/\"weak\"")}
        } finally { http.stop(0) }
    }
}
