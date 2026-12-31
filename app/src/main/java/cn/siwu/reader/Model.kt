package cn.siwu.reader

import org.json.JSONObject
import org.json.JSONArray
import java.net.URI
import java.security.MessageDigest

fun String.digest() = MessageDigest.getInstance("SHA-256").digest(toByteArray()).joinToString("") { "%02x".format(it) }
fun endpoint(input: String, debug: Boolean): String {
    val uri = URI(input.trim().trimEnd('/'))
    require(!uri.host.isNullOrBlank() && uri.userInfo == null && uri.query == null && uri.fragment == null)
    require(uri.scheme == "https" || (debug && uri.scheme == "http" && uri.host == "127.0.0.1")) { "请使用 HTTPS 地址" }
    return uri.toASCIIString()
}
fun JSONObject.str(k: String) = if (isNull(k)) "" else optString(k)
fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
fun JSONObject.namesAt(k: String): List<String> {
    val a = optJSONArray(k) ?: return emptyList()
    return (0 until a.length()).map { a.optJSONObject(it)?.str("name") ?: a.getString(it) }.filter { it.isNotBlank() }
}
data class Position(val cfi:String="", val href:String="", val percent:Double=0.0, val time:String="") {
    fun json() = JSONObject().put("cfi",cfi).put("href",href).put("percentage",percent).put("time",time)
    fun payload(id: Long, file: Long) = JSONObject().put("bookId",id)
        .put("epubProgress",json().apply { remove("time") })
        .put("fileProgress",JSONObject().put("bookFileId",file).put("positionData",cfi)
            .put("positionHref",href).put("progressPercent",percent))
    fun same(other:Position) = cfi == other.cfi && kotlin.math.abs(percent-other.percent) <= 0.05001 // Grimmory rounds to tenths on read
    companion object {
        fun parse(j:JSONObject?, t:String?=null) = if(j==null) Position() else
            Position(j.str("cfi"),j.str("href"),j.optDouble("percentage",0.0).coerceIn(0.0,100.0),t ?: j.str("time"))
    }
}
class Book(val raw:JSONObject) {
    val id = raw.getLong("id")
    private val primary = raw.optJSONObject("primaryFile")
    val file = primary?.optLong("id") ?: 0L
    val epub = file>0 && primary?.str("bookType").equals("EPUB",true)
    val kb = primary?.optLong("fileSizeKb") ?: 0
    val key = "${id}_$file"
    private val m = raw.optJSONObject("metadata") ?: JSONObject()
    val title = m.str("title").ifBlank { raw.str("title").ifBlank { primary?.str("fileName") ?: "无题" } }
    val authors = m.namesAt("authors")
    val series = m.str("seriesName").trim()
    val number = m.str("seriesNumber").toBigDecimalOrNull()
    val volume = number?.stripTrailingZeros()?.toPlainString()?.let { "卷 $it" }.orEmpty()
    val shelves = raw.namesAt("shelves")
    val categories = m.namesAt("categories")
    val tags = m.namesAt("tags")
    val added = raw.str("addedOn")
    val cover = key+"_"+m.str("coverUpdatedOn").digest().take(10)+".jpg"
    val remote = Position.parse(raw.optJSONObject("epubProgress"),raw.str("lastReadTime"))
    fun groups(index:Int) = when(index) {
        0 -> listOf(series.ifBlank { "未归系列" })
        2 -> authors
        3 -> shelves
        4 -> categories
        else -> tags
    }
    fun matches(query:String) = (listOf(title,series,volume)+authors+shelves+categories+tags).any { it.contains(query,true) }
}
val volumeOrder = compareBy<Book> { it.number == null }.thenBy { it.number }.thenBy { it.title }.thenBy { it.id }
enum class Decision { PULL, ACK, SEND, CONFLICT }
fun decide(base:Position, local:Position?, remote:Position):Decision = when {
    local == null -> Decision.PULL
    remote.same(local) -> Decision.ACK
    remote == base -> Decision.SEND
    else -> Decision.CONFLICT
}
