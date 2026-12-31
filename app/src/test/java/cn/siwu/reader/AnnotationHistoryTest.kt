package cn.siwu.reader

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AnnotationHistoryTest {
    private val book="1_15"
    private val a=AnnotationHistory
    private fun mark(text:String="海边".repeat(80))=JSONObject().put("href","epubcfi(/6/2!/4,/2:0,/2:160)")
        .put("highlight",true).put("quote",text).put("name",text.take(100)).put("note","私密笔记")
    private fun changed(rows:List<JSONObject>,note:String,device:String) =
        a.edit(book,rows,mark().put("note",note),false,device,5)
    private val original get()=a.edit(book,emptyList(),mark(),false,"A",15)

    @Test fun oldBookmarksAndHighlightsAreDistinctAndIdempotent() {
        val old=mark().apply{remove("quote");remove("note")}
        val legacy=JSONObject().put("marks",JSONArray(listOf(old,old,mark().put("highlight",false))))
        val migrated=a.read(book,legacy)
        assertEquals(2,migrated.size)
        assertEquals(2,migrated.map { it.str("id") }.distinct().size)
        assertEquals(migrated.toString(),a.merge(book,migrated+migrated).toString())
    }

    @Test fun deletionSurvivesStaleSnapshotAndLegacyRestore() {
        val first=original
        val removed=a.edit(book,first,first.single(),true,"A",2)
        val backup=JSONObject()
        a.write(backup,removed,false)
        assertEquals(0,backup.getJSONArray("marks").length())
        assertFalse(backup.toString().contains("私密"))
        val newest=a.combine(book,a.read(book,backup),first+mark())
        assertTrue(a.visible(newest).isEmpty())
        val undo=a.edit(book,newest,first.single(),false,"A",1)
        assertEquals(1,a.visible(a.merge(book,undo+removed)).size)
    }

    @Test fun concurrentNotesAndDeleteArePreservedWithoutWallClockWins() {
        val left=changed(original,"山","A")
        val right=changed(original,"海","B")
        val merged=a.merge(book,left+right)
        assertEquals(merged.toString(),a.merge(book,right+left+left).toString())
        assertEquals(2,merged.size)
        val note=a.visible(merged).single().str("note")
        assertTrue("山" in note && "海" in note)
        val deleted=a.edit(book,left,left.single(),true,"A",9)
        val conflict=a.merge(book,deleted+right)
        assertEquals(2,conflict.size)
        assertTrue(a.visible(conflict).isEmpty())
        assertEquals(1,changed(merged,"保留","B").size)
    }

    @Test fun privacyIsExplicitAndRoundTrips() {
        val local=original
        val lite=JSONObject()
        a.write(lite,local,false)
        assertFalse(lite.toString().contains("私密"))
        val cloud=a.read(book,lite)
        assertEquals(100,cloud.single().str("name").length)
        assertFalse(cloud.single().has("quote"))
        assertEquals("私密笔记",a.combine(book,local,cloud).single().str("note"))
        val full=JSONObject()
        a.write(full,local,true)
        assertEquals("私密笔记",a.read(book,full).single().str("note"))
        assertEquals(160,a.read(book,full).single().str("quote").length)
    }

    @Test fun redactedEditsNeverEraseLocalText() {
        val local=original
        val cloud=JSONObject()
        a.write(cloud,local,false)
        val summary=a.read(book,cloud)
        val update=a.edit(book,summary,summary.single().put("style","underline"),false,"B",7)
        val m=a.combine(book,local,update).single()
        assertEquals("私密笔记",m.str("note"))
        assertEquals("underline",m.str("style"))
    }

    @Test fun rejectsFutureVersionsAndForeignMarkup() {
        assertThrows(IllegalArgumentException::class.java) { a.read(book,JSONObject().put("annotationVersion",9)) }
        assertThrows(IllegalArgumentException::class.java) { a.merge(book,listOf(mark().put("href","https://invalid.example"))) }
        val row=a.merge(book,listOf(mark().put("style","invalid").put("color",999).put("html","unused"))).single()
        assertEquals("highlight",row.str("style"))
        assertEquals(3,row.optInt("color"))
        assertFalse(row.has("html"))
    }
}
