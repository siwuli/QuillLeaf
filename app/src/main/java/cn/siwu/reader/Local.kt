package cn.siwu.reader

import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.time.Instant

val localId="siwu-standalone-v1".digest()
val Store.standalone get()=id==localId

fun Store.importEpub(uri:Uri):Book {
    check(standalone)
    val resolver=ctx.contentResolver
    val label=resolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use {
        if(it.moveToFirst()) it.getString(0) else null
    } ?: "EPUB"
    val temp=File.createTempFile("import",".part",dir)
    try {
        val hash=MessageDigest.getInstance("SHA-256")
        requireNotNull(resolver.openInputStream(uri)).use {input->
            temp.outputStream().use {out->
                val buf=ByteArray(65536)
                while(true) {
                    val n=input.read(buf)
                    if(n<0) break
                    require(temp.length()+n<=536870912)
                    out.write(buf,0,n)
                    hash.update(buf,0,n)
                }
            }
        }
        verifyEpub(temp)
        val digest=hash.digest().joinToString("") {"%02x".format(it)}
        val b=Book(JSONObject().put("id",digest.take(15).toLong(16))
            .put("title",label.substringBeforeLast('.')).put("addedOn",Instant.now().toString())
            .put("primaryFile",JSONObject().put("id",digest.substring(15,30).toLong(16)).put("bookType","EPUB")))
        synchronized(this) {
            if(!file(b).exists()) check(temp.renameTo(file(b)))
            put("catalog",JSONArray((listOf(b)+catalog()).distinctBy {it.key}.map {it.raw}))
        }
        return b
    } finally {temp.delete()}
}
