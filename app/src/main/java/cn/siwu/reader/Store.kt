package cn.siwu.reader

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Handler
import android.os.Looper
import androidx.work.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32
import java.util.zip.ZipFile

fun verifyEpub(file:File) {
    ZipFile(file).use { zip ->
        require(zip.getEntry("META-INF/container.xml")!=null && zip.size() in 2..15000)
        var total=0L
        val buffer=ByteArray(65536)
        for(entry in zip.entries()) {
            require(entry.size in 0..268435456)
            total+=entry.size
            require(total<=1073741824)
            val crc=CRC32()
            zip.getInputStream(entry).use { input ->
                var n=0L
                while(true) {
                    val count=input.read(buffer)
                    if(count<0) break
                    n+=count
                    require(n<=entry.size)
                    crc.update(buffer,0,count)
                }
                require(n==entry.size && crc.value==entry.crc)
            }
        }
    }
}
class Store private constructor(val ctx:Context,val id:String):SQLiteOpenHelper(ctx,"$id.db",null,1) {
    companion object {
        private val cache=ConcurrentHashMap<String,Store>()
        fun of(ctx:Context,id:String)=cache.computeIfAbsent(id) { Store(ctx.applicationContext,it) }
    }
    val dir=File(ctx.filesDir,id).apply { mkdirs() }
    val vault=Vault(ctx)
    val api=Api(vault,id)
    val changes=MutableStateFlow(0)
    val configChanges=MutableStateFlow(0)
    val syncLock=Any()
    private val progressQueues=ConcurrentHashMap<String,ProgressQueue>()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private var pendingSync:Runnable?=null
    override fun onCreate(db:SQLiteDatabase) = db.execSQL("CREATE TABLE state(k TEXT PRIMARY KEY,v TEXT NOT NULL)")
    override fun onUpgrade(db:SQLiteDatabase,old:Int,new:Int)=Unit
    fun get(k:String):String {
        if (k=="davBackup" || k.startsWith("marks:")) {
            // Large backups can exceed the Android CursorWindow. Read UTF-8
            // in byte slices within one snapshot, then decode once.
            val db=readableDatabase
            db.beginTransactionNonExclusive()
            try {
                val bytes=java.io.ByteArrayOutputStream()
                while(true) {
                    val part=db.rawQuery("SELECT substr(CAST(v AS BLOB),?,262144) FROM state WHERE k=?",
                        arrayOf((bytes.size()+1).toString(),k)).use { c ->
                        if (c.moveToFirst()) c.getBlob(0) else null
                    } ?: break
                    bytes.write(part)
                    if(part.size<262144) break
                }
                db.setTransactionSuccessful()
                return bytes.toString("UTF-8")
            } finally { db.endTransaction() }
        }
        return readValue(k)
    }
    private fun readValue(k:String):String=readableDatabase.rawQuery("SELECT v FROM state WHERE k=?",arrayOf(k)).use {
        if(it.moveToFirst()) it.getString(0) else ""
    }
    fun obj(k:String)=JSONObject(get(k).ifBlank { "{}" })
    fun list(k:String)=JSONArray(get(k).ifBlank { "[]" })
    fun keys(prefix:String)=readableDatabase.rawQuery("SELECT k FROM state WHERE k LIKE ? ORDER BY rowid",arrayOf("$prefix%")).use {
        buildList { while(it.moveToNext()) add(it.getString(0).removePrefix(prefix)) }
    }
    fun put(k:String,v:Any?) {
        if(v==null) writableDatabase.delete("state","k=?",arrayOf(k))
        else writableDatabase.execSQL("INSERT OR REPLACE INTO state VALUES(?,?)",arrayOf(k,v.toString()))
        changes.update { it+1 }
        if(k=="config") configChanges.update { it+1 }
    }
    fun refresh():List<Book> {
        val books=api.books()
        put("catalog",JSONArray(books.map { it.raw }))
        return books
    }
    fun catalog()=list("catalog").objects().map(::Book)
    fun file(book:Book)=File(dir,book.key+".epub")
    fun status(book:Book)=if(file(book).isFile) "已下载" else get("download:"+book.key).ifBlank { "下载" }
    fun request(books:List<Book>) {
        for(b in books.filter { it.epub && !file(it).exists() }) {
            put("download:"+b.key,"排队中")
            put("queue:"+b.key,b.raw)
        }
        schedule(true)
    }
    fun pause(b:Book) {
        put("queue:"+b.key,null)
        put("download:"+b.key,"继续下载")
    }
    fun fetch(b:Book) {
        val tag="queue:"+b.key
        val state="download:"+b.key
        val part=File(dir,b.key+".part")
        val start=part.length()
        if(get(tag).isEmpty()) return
        put(state,"下载中")
        val live=api.detail(b.id)
        check(live.key==b.key && live.epub)
        val headers=if(start>0) mapOf("Range" to "bytes=$start-") else emptyMap()
        api.call("/books/${b.id}/download",headers=headers) { c ->
            val append=c.responseCode==206
            val range=c.getHeaderField("Content-Range").orEmpty()
            if(append) require(range.startsWith("bytes $start-"))
            val expected=if(append) range.substringAfter('/').toLong() else c.contentLengthLong
            val buf=ByteArray(65536)
            c.inputStream.use { input ->
                java.io.FileOutputStream(part,append).use { out ->
                    while(true) {
                        if(get(tag).isBlank()) return@call
                        val count=input.read(buf)
                        if(count<0) break
                        out.write(buf,0,count)
                        require(part.length()<=536870912)
                    }
                    out.fd.sync()
                }
            }
            check(expected<0 || part.length()==expected)
            if(live.kb>0) check(kotlin.math.abs(part.length()-live.kb*1024)<=1024)
            verifyEpub(part)
            if(get(tag).isNotEmpty()) {
                check(part.renameTo(file(b)))
                put(tag,null)
                put(state,null)
            }
        }
    }
    private fun positionOf(b:Book,p:JSONObject?):Position {
        if(p?.has("local")==true) return Position.parse(p.optJSONObject("local"))
        val base=Position.parse(p?.optJSONObject("base") ?: return b.remote)
        return if(b.remote.time>base.time) b.remote else base
    }
    fun position(b:Book):Position=positionOf(b,obj("pos:"+b.key))
    fun positions(books:List<Book>):Map<String,Position> {
        if(books.isEmpty()) return emptyMap()
        val keys=books.mapTo(HashSet()) { "pos:"+it.key }
        val rows=HashMap<String,JSONObject>()
        readableDatabase.rawQuery("SELECT k,v FROM state WHERE k LIKE 'pos:%'",null).use { c ->
            while(c.moveToNext()) {
                val key=c.getString(0)
                if(key in keys) rows[key]=JSONObject(c.getString(1))
            }
        }
        return books.associate { it.key to positionOf(it,rows["pos:"+it.key]) }
    }
    /**
     * One persistent writer per book. A reader visit gets a fresh monotonic
     * epoch; leaving that reader only retires its own session, never the queue.
     */
    internal fun beginProgress(b:Book,onError:(Throwable)->Unit):ProgressSession {
        val queue=progressQueues.computeIfAbsent(b.key) {
            ProgressQueue("progress-${b.key}") { _,raw ->
                val saved=JSONObject(raw)
                save(b,Position.parse(saved),saved)
            }
        }
        return ProgressSession(queue,queue.beginSession(onError))
    }
    @Synchronized fun save(b:Book,loc:Position,anchor:JSONObject?=null) {
        val db=writableDatabase
        db.beginTransaction()
        try {
            // Anchor and position are one crash-consistent local update.
            if(anchor!=null) db.execSQL("INSERT OR REPLACE INTO state VALUES(?,?)",arrayOf("anchor:"+b.key,anchor.toString()))
            val p=obj("pos:"+b.key)
            if(!p.has("base")) p.put("base",b.remote.json())
            p.put("local",loc.copy(time=Instant.now().toString()).json())
            db.execSQL("INSERT OR REPLACE INTO state VALUES(?,?)",arrayOf("pos:"+b.key,p.toString()))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        changes.update { it+if(anchor==null) 1 else 2 }
        schedule()
    }
    fun sync(b:Book):Position = synchronized(syncLock) {
        val live=api.detail(b.id)
        check(live.key==b.key)
        val remote=live.remote
        val k="pos:"+b.key
        val snapshot=get(k)
        val p=JSONObject(snapshot.ifBlank { "{}" })
        val local=p.optJSONObject("local")?.let { Position.parse(it) }
        val base=Position.parse(p.optJSONObject("base"))
        val choice=decide(base,local,remote)
        val result=if(choice==Decision.SEND) {
            api.call("/books/progress",local!!.payload(b.id,b.file)) { it.responseCode }
            api.detail(b.id).remote
        } else remote
        synchronized(this) {
            val current=obj(k)
            if(get(k)==snapshot) {
                if(choice==Decision.CONFLICT || (choice==Decision.SEND && !result.same(local!!))) {
                    put(k,p.put("conflict",result.json()))
                } else put(k,JSONObject().put("base",result.json()))
            } else if(choice==Decision.SEND && result.same(local!!)) put(k,current.put("base",result.json()))
            position(b)
        }
    }
    @Synchronized fun resolve(b:Book,useLocal:Boolean) {
        val k="pos:"+b.key
        val p=obj(k)
        val remote=p.getJSONObject("conflict")
        p.remove("conflict")
        if(!useLocal) p.remove("local")
        put(k,p.put("base",remote))
        if(useLocal) schedule()
    }
    fun schedule(download:Boolean=false) {
        pendingSync?.let { mainHandler.removeCallbacks(it); pendingSync=null }
        val name=if(download) "download" else "sync"
        val request=OneTimeWorkRequestBuilder<Transfer>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(workDataOf("id" to id,"mode" to name))
            .setInitialDelay(if(download) 0L else 3L,TimeUnit.SECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL,10,TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(id+name,if(download) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE,request)
    }
    @Synchronized fun configure(next:JSONObject) {
        put("config",settings(next))
        if(get("davOn")=="1") {
            put("davStatus","等待同步")
            // Local storage is authoritative first. WebDAV uploads are coalesced and delayed so a
            // slider drag never starts a burst of writes; WorkManager still persists the pending job.
            pendingSync?.let { mainHandler.removeCallbacks(it) }
            val pending=object:Runnable { override fun run() { pendingSync=null; schedule() } }
            pendingSync=pending
            mainHandler.postDelayed(pending,2500L)
        }
    }
}
class Transfer(ctx:Context,params:WorkerParameters):Worker(ctx,params) {
    override fun doWork():Result {
        val id=inputData.getString("id") ?: return Result.failure()
        val db=Store.of(applicationContext,id)
        if(!db.standalone && db.vault.get(id)==null) return Result.success()
        var retry=false
        if(inputData.getString("mode")=="download") {
            for(key in db.keys("queue:")) {
                if(isStopped) return Result.retry()
                val raw=db.get("queue:$key")
                if(raw.isBlank()) continue
                val b=Book(JSONObject(raw))
                try { db.fetch(b) } catch(e:Exception) {
                    if(db.get("queue:$key").isBlank()) continue
                    if(e is IOException && (e !is Failure || e.code>=500) && runAttemptCount<4) {
                        db.put("download:$key","等待重试")
                        retry=true
                    } else {
                        File(db.dir,"$key.part").delete()
                        db.put("queue:$key",null)
                        db.put("download:$key","重试")
                    }
                }
            }
        } else {
            if(db.get("davOn")=="1") {
                try {db.davSync()} catch(e:Exception) {
                    db.put("davStatus",if(e is Failure) "同步失败（${e.code}）" else "请检查网络、目录和 ETag")
                    if(BuildConfig.DEBUG) android.util.Log.w("SiwuDav",e.javaClass.simpleName+" "+e.stackTrace.firstOrNull {it.className.startsWith("cn.siwu")})
                    retry=e is IOException
                }
            }
            if(db.standalone) return if(retry) Result.retry() else Result.success()
            for(b in db.catalog()) {
                val p=db.obj("pos:"+b.key)
                if(p.has("local") && !p.has("conflict")) {
                    try { db.sync(b) } catch(e:Exception) { retry=true }
                }
            }
        }
        return if(retry) Result.retry() else Result.success()
    }
}
