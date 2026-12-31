package cn.siwu.reader

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Replicated, per-range multi-value register. Every record carries the vector
 * seen by its writer. Keep concurrent revisions, suppress superseded ones.
 * A concurrent deletion hides the mark until an explicit edit observes it.
 * Wall clocks are for display only.
 */
internal object AnnotationHistory {
    private fun vector(m:JSONObject): Map<String,Long> {
        val v=m.optJSONObject("clock") ?: return emptyMap()
        return v.keys().asSequence().associateWith { key ->
            require(key.length in 1..80)
            v.getLong(key).also { require(it in 1 until Long.MAX_VALUE) }
        }
    }

    private fun joined(items:List<JSONObject>):MutableMap<String,Long> {
        val v=sortedMapOf<String,Long>()
        for(m in items) for((device,n) in vector(m)) v[device]=maxOf(n,v[device] ?: 0L)
        return v
    }

    private fun dominates(a:JSONObject,b:JSONObject):Boolean {
        val x=vector(a)
        val y=vector(b)
        return x!=y && y.all { (d,n)-> (x[d] ?: 0L)>=n }
    }

    private fun sanitize(book:String,raw:JSONObject):JSONObject {
        val href=raw.str("href")
        require(href.startsWith("epubcfi(") && href.endsWith(")") && href.length<=65536)
        val highlight=raw.optBoolean("highlight")
        val id=markId(book,href,highlight)
        val row=JSONObject().put("id",id).put("href",href).put("highlight",highlight)
            .put("clock",JSONObject(vector(raw).toSortedMap()))
            .put("updatedAt",raw.optLong("updatedAt",0))
        if (raw.optBoolean("deleted")) return row.put("deleted",true)
        row.put("name",raw.str("name").take(512))
        if (highlight) {
            val quote=raw.str("quote")
            val note=raw.str("note")
            require(quote.length<=250000 && note.length<=32000)
            row.put("style",if(raw.str("style")=="underline") "underline" else "highlight")
                .put("color",raw.optInt("color",0).coerceIn(0,3))
            if (raw.has("quote")) row.put("quote",quote)
            if (raw.has("note")) row.put("note",note)
        }
        return row
    }

    fun merge(book:String, rows:List<JSONObject>):List<JSONObject> =
        rows.map { sanitize(book,it) }.groupBy { it.str("id") }.toSortedMap().values.flatMap { siblings ->
            val unique=siblings.distinctBy { it.toString() }
            val heads=unique.filter { a -> unique.none { b -> dominates(b,a) } }
            heads.groupBy { vector(it) }.values.flatMap { same ->
                // v1 summaries and redacted v2 copies must not erase the full entry.
                same.filterNot { m ->
                    !m.has("quote") && !m.has("note") && same.any { it.has("quote") || it.has("note") }
                }
            }.sortedBy { it.toString() }
        }

    fun visible(rows:List<JSONObject>):List<JSONObject> =
        rows.groupBy { it.str("id") }.values.mapNotNull { siblings ->
            if (siblings.any { it.optBoolean("deleted") }) return@mapNotNull null
            val item=JSONObject(siblings.last().toString())
            val notes=siblings.map { it.str("note") }.filter(String::isNotBlank).distinct()
            if (notes.size>1) item.put("note",notes.joinToString("\n\n—— 另一端的笔记 ——\n\n"))
            if (siblings.size>1) item.put("concurrent",true)
            item
        }.sortedBy { it.optLong("updatedAt",0) }

    fun edit(book:String, rows:List<JSONObject>, value:JSONObject, remove:Boolean, device:String,
             now:Long=System.currentTimeMillis()):List<JSONObject> {
        val m=sanitize(book,value)
        val id=m.str("id")
        val clock=joined(rows.filter { it.str("id")==id })
        clock[device]=(clock[device] ?: 0L)+1
        m.put("clock",JSONObject(clock)).put("updatedAt",now).put("deleted",remove)
        return merge(book,rows.filterNot { it.str("id")==id }+m)
    }

    fun read(book:String,entry:JSONObject?):List<JSONObject> {
        if(entry==null) return emptyList()
        require(entry.optInt("annotationVersion",1) in 1..2)
        val history=entry.optJSONArray("annotationHistory")?.objects().orEmpty()
        val old=entry.optJSONArray("marks")?.objects().orEmpty()
        return merge(book,history + old.filter { m ->
            m.str("href").startsWith("epubcfi(") && history.none {
                it.str("href")==m.str("href") && it.optBoolean("highlight")==m.optBoolean("highlight")
            }
        })
    }

    // Keep the original summary format readable by version 1. Only an explicit
    // full-text opt-in (or a user-initiated file export) may include notes.
    fun write(entry:JSONObject,rows:List<JSONObject>,details:Boolean) {
        val projected=rows.map { row -> JSONObject(row.toString()).apply {
            if (!details) {
                remove("note")
                remove("quote")
                if (optBoolean("highlight") && has("name")) put("name",str("name").take(100))
            }
        } }
        val summaries=visible(projected).map { row ->
            JSONObject().put("name",row.str("name").take(100)).put("href",row.str("href"))
                .put("highlight",row.optBoolean("highlight"))
        }
        entry.put("annotationVersion",2).put("annotationHistory",JSONArray(projected))
            .put("marks",JSONArray(summaries))
    }

    fun combine(book:String,existing:List<JSONObject>,incoming:List<JSONObject>):List<JSONObject> {
        // A redacted incoming update can update style, never erase private text.
        val filled=incoming.map { raw ->
            val item=JSONObject(raw.toString())
            if (!item.optBoolean("deleted") && item.optBoolean("highlight")) {
                val prior=existing.filter { it.str("id")==item.str("id") && !it.optBoolean("deleted") }
                for (field in listOf("quote","note")) if (!item.has(field)) {
                    prior.lastOrNull { it.has(field) }?.let { item.put(field,it.str(field)) }
                }
            }
            item
        }
        return merge(book,existing+filled)
    }
}

internal fun Store.deviceId() = synchronized(this) {
    get("device").ifBlank { UUID.randomUUID().toString().also { put("device",it) } }
}

/** One SQLite transaction for the version set, migration marker and dirty token.
 * One row per revision avoids the CursorWindow limit for collections of excerpts.
 * Legacy JSON remains available for rollback, but is read exactly once. */
internal fun Store.annotations(book:String, edit:((List<JSONObject>)->List<JSONObject>)?=null):List<JSONObject> {
    val prefix="annotations2:$book:"
    val marker="migrated2:$book"
    val db=writableDatabase
    var changed=false
    db.beginTransaction()
    try {
        val migrated=get(marker)=="1"
        val prior=if (migrated) db.rawQuery("SELECT v FROM state WHERE substr(k,1,?)=? ORDER BY rowid",
            arrayOf(prefix.length.toString(),prefix)).use { c ->
            buildList { while(c.moveToNext()) add(JSONObject(c.getString(0))) }
        } else AnnotationHistory.merge(book,list("marks:$book").objects())
        val next=edit?.invoke(prior) ?: prior
        if (!migrated || edit!=null) {
            fun write(k:String,v:String) = db.execSQL("INSERT OR REPLACE INTO state VALUES(?,?)",arrayOf(k,v))
            db.delete("state","substr(k,1,?)=?",arrayOf(prefix.length.toString(),prefix))
            next.forEachIndexed { n,obj -> write(prefix+n,obj.toString()) }
            write(marker,"1")
            if (edit!=null) write("annotationDirty:$book",UUID.randomUUID().toString())
            changed=true
        }
        db.setTransactionSuccessful()
        return next
    } finally {
        db.endTransaction()
        if(changed) changes.value++
    }
}

internal fun Store.activeAnnotations(book:String) = JSONArray(AnnotationHistory.visible(annotations(book)))

internal fun Store.updateMark(book:String,item:JSONObject,remove:Boolean):JSONArray {
    val device=deviceId()
    val after=annotations(book) { AnnotationHistory.edit(book,it,item,remove,device) }
    if (get("davOn")=="1" && vault.get("dav$id")?.optBoolean("books")==true) schedule()
    return JSONArray(AnnotationHistory.visible(after))
}
