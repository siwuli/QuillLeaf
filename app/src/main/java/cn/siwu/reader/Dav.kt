package cn.siwu.reader

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import org.json.JSONObject
import org.json.JSONArray
import java.io.File
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.text.input.PasswordVisualTransformation
import android.util.Base64
import java.io.IOException

fun Store.packet(includeBooks:Boolean,details:Boolean=false):JSONObject {
    val device=deviceId()
    return JSONObject().put("version",1).put("device",device).put("account",id)
        .put("settings",settings(obj("config"))).apply {
            if(includeBooks) {
                val saved=JSONObject()
                for(b in catalog()) {
                    val history=annotations(b.key)
                    val p=position(b)
                    if(history.isNotEmpty() || p.cfi.isNotBlank()) {
                        val item=JSONObject().put("location",p.json())
                        AnnotationHistory.write(item,history,details)
                        saved.put(b.key,item)
                    }
                }
                put("books",saved)
            }
        }
}
fun Store.restore(packet:JSONObject) {
    require(packet.getInt("version")==1)
    val config=packet.getJSONObject("settings")
    val books=packet.optJSONObject("books")
    if(books!=null) {
        require(packet.str("account")==id)
        val db=writableDatabase
        db.beginTransaction()
        try {
            for(b in catalog()) {
                val entry=books.optJSONObject(b.key) ?: continue
                val saved=AnnotationHistory.read(b.key,entry)
                val loc=Position.parse(entry.optJSONObject("location"))
                annotations(b.key) { prior ->
                    val all=AnnotationHistory.combine(b.key,prior,saved)
                    // Import positions as bookmarks only. Never undo a tombstone.
                    if(loc.cfi.startsWith("epubcfi(") && all.none { it.str("href")==loc.cfi })
                        AnnotationHistory.merge(b.key,all+JSONObject().put("href",loc.cfi)
                            .put("name","备份位置 · %.1f%%".format(loc.percent)))
                    else all
                }
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    configure(config)
}
internal fun putDavSnapshot(url:String,basic:String,snapshot:JSONObject,previousTag:String?):String {
    val condition=if(previousTag==null) mapOf("If-None-Match" to "*") else {
        require(previousTag.isNotBlank() && !previousTag.startsWith("W/"))
        mapOf("If-Match" to previousTag)
    }
    val write=connect(url,"PUT",basic,snapshot,condition)
    try {
        if(write.responseCode !in 200..299) throw Failure(write.responseCode)
        return write.getHeaderField("ETag").orEmpty()
    } finally {write.disconnect()}
}

fun Store.davSync() = synchronized(syncLock) {
    val auth=vault.get("dav$id") ?: return@synchronized
    val url=auth.getString("url")+"/siwu-$id.json"
    val basic="Basic "+Base64.encodeToString((auth.getString("user")+":"+auth.getString("pass")).toByteArray(),Base64.NO_WRAP)
    val include=auth.optBoolean("books")
    val dirty=if(include) keys("annotationDirty:").associateWith { get("annotationDirty:$it") } else emptyMap()
    val snapshot=packet(include,include && auth.optBoolean("annotationDetails"))
    val old=obj("davBase")
    val getRemote=connect(url,"GET",basic)
    val etag:String
    val remote:JSONObject?
    try {
        if(getRemote.responseCode==404) { remote=null;etag="" }
        else {
            remote=getRemote.json()
            require(remote.getInt("version")==1 && remote.str("account")==id)
            etag=getRemote.getHeaderField("ETag").orEmpty()
            require(etag.isNotEmpty() && !etag.startsWith("W/"))
        }
    } finally {getRemote.disconnect()}
    if(vault.get("dav$id")?.toString()!=auth.toString()) return@synchronized
    val localConfig=snapshot.getJSONObject("settings").toString()
    val remoteConfig=remote?.let {settings(it.getJSONObject("settings")).toString()}
    val localChanged=localConfig!=old.str("settings")
    val remoteChanged=etag!=old.str("etag")
    if(remoteChanged && localChanged && remote!=null && remoteConfig!=localConfig) {
        put("davConflict",JSONObject().put("etag",etag).put("data",JSONObject().put("settings",remote.getJSONObject("settings"))))
        put("davStatus","本机与云端配置都有改动")
        return@synchronized
    }
    if(remote!=null && remoteChanged && !localChanged) {
        if(packet(false).getJSONObject("settings").toString()!=localConfig) throw IOException()
        put("config",settings(remote.getJSONObject("settings")))
        snapshot.put("settings",settings(remote.getJSONObject("settings")))
    }
    if(!include && remote?.has("books")==true) snapshot.put("books",remote.getJSONObject("books"))
    if(include && remote?.has("books")==true) {
        val merged=JSONObject(remote.getJSONObject("books").toString())
        val local=snapshot.getJSONObject("books")
        for(key in local.keys()) {
            val item=local.getJSONObject(key)
            val other=merged.optJSONObject(key)
            val localRows=AnnotationHistory.read(key,item) // already filtered by consent
            val cloudRows=AnnotationHistory.read(key,other)
            var all=AnnotationHistory.combine(key,cloudRows,localRows)
            val loc=other?.optJSONObject("location")
            if(loc!=null && loc.str("cfi")!=item.getJSONObject("location").str("cfi") &&
                loc.str("cfi").startsWith("epubcfi(") && all.none { it.str("href")==loc.str("cfi") })
                all=AnnotationHistory.merge(key,all+JSONObject().put("href",loc.str("cfi")).put("name","另一端的位置"))
            // Preserve already remote notes even when this device only sends summaries.
            AnnotationHistory.write(item,all,true)
            merged.put(key,item)
        }
        snapshot.put("books",merged)
    }
    val nextConfig=snapshot.getJSONObject("settings").toString()
    val newTag=if(remote==null || remoteConfig!=nextConfig ||
        (include && snapshot.optJSONObject("books")?.toString().orEmpty()!=remote.optJSONObject("books")?.toString().orEmpty()) ||
        (include && snapshot.optJSONObject("books")?.toString().orEmpty().digest()!=old.str("backup"))) {
        if (vault.get("dav$id")?.toString()!=auth.toString()) return@synchronized
        putDavSnapshot(url,basic,snapshot,if(remote==null) null else etag)
    } else etag
    if(vault.get("dav$id")?.toString()!=auth.toString()) return@synchronized
    if(include) {
        put("davBackup",snapshot)
        for ((key,token) in dirty) if (snapshot.optJSONObject("books")?.has(key)==true)
            writableDatabase.delete("state","k=? AND v=?",arrayOf("annotationDirty:$key",token))
    }
    put("davBase",JSONObject().put("settings",nextConfig).put("etag",newTag).put("backup",snapshot.optJSONObject("books")?.toString().orEmpty().digest()))
    put("davConflict",null)
    put("davStatus","已同步")
}

@Composable fun DavPanel(db:Store,version:Int) {
    val enabled=remember(version){db.get("davOn")=="1"}
    var url by remember {mutableStateOf("")}
    var user by remember {mutableStateOf("")}
    var pass by remember {mutableStateOf("")}
    var books by remember {mutableStateOf(false)}
    var message by remember {mutableStateOf("")}
    val resolver=LocalContext.current.contentResolver
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri->
        if(uri!=null) message=runCatching {
            requireNotNull(resolver.openOutputStream(uri)).use {it.write(db.packet(true,true).toString().toByteArray())}
            "已导出"
        }.getOrDefault("导出失败")
    }
    val import=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {uri->
        if(uri!=null) message=runCatching {
            val text=requireNotNull(resolver.openInputStream(uri)).bufferedReader().use {it.readText()}
            db.restore(JSONObject(text))
            "已导入配置，备份位置已加入书签"
        }.getOrDefault("备份无效或账号不同")
    }
    Column(Modifier.fillMaxWidth().imePadding(),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        if(!enabled) {
            SettingsSectionLabel("WebDAV 配置同步")
            SettingsCard {
                Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(url,{url=it},Modifier.fillMaxWidth(),singleLine=true,label={Text("已有目录的 HTTPS 地址")})
                    OutlinedTextField(user,{user=it},Modifier.fillMaxWidth(),singleLine=true,label={Text("WebDAV 用户名")})
                    OutlinedTextField(pass,{pass=it},Modifier.fillMaxWidth(),singleLine=true,label={Text("应用密码")},visualTransformation=PasswordVisualTransformation())
                    Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable {books=!books},verticalAlignment=Alignment.CenterVertically) {
                        Checkbox(books,{books=it})
                        Text("另备份书签、划线摘要与位置",fontSize=14.sp)
                    }
                    CompactAction("启用配置同步",onClick={
                        runCatching {
                            db.vault.put("dav"+db.id,JSONObject().put("url",endpoint(url,BuildConfig.DEBUG)).put("user",user).put("pass",pass).put("books",books))
                            pass=""
                            db.put("davBase",null)
                            db.put("davOn","1")
                            db.put("davStatus","等待同步")
                            db.schedule()
                            message=""
                        }.onFailure {message="请检查地址"}
                    },modifier=Modifier.fillMaxWidth(),enabled=url.isNotBlank() && pass.isNotBlank(),
                        container=MaterialTheme.colorScheme.primary,contentColor=MaterialTheme.colorScheme.onPrimary)
                }
            }
            Text(if(books) "划线摘要最多 100 字，完整选文和笔记需另行开启。" else "仅同步阅读配置和字体标识。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            SettingsSectionLabel("WebDAV")
            SettingsCard {
                InfoRow("同步状态",db.get("davStatus").ifBlank{"等待同步"})
                val auth=remember(version) { db.vault.get("dav"+db.id) }
                if(auth?.optBoolean("books")==true) {
                    SettingDivider()
                    SwitchRow("备份完整选文与笔记",auth.optBoolean("annotationDetails")) { enabled ->
                        db.vault.put("dav"+db.id,JSONObject(auth.toString()).put("annotationDetails",enabled))
                        db.put("davStatus","等待同步")
                        db.schedule()
                    }
                    InfoRow("恢复方式","手动导入，关闭不清除云端旧备份")
                }
                val conflict=db.obj("davConflict")
                if(conflict.has("data")) {
                    SettingDivider()
                    InfoRow("配置冲突","本机与云端选择其一")
                    Row(Modifier.fillMaxWidth().padding(horizontal=6.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        TextButton({db.put("davBase",JSONObject().put("etag",conflict.str("etag")));db.schedule()}){Text("保留本机")}
                        TextButton({db.configure(conflict.getJSONObject("data").getJSONObject("settings"))}){Text("采用云端")}
                    }
                }
                SettingDivider()
                Row(Modifier.fillMaxWidth().padding(horizontal=6.dp),verticalAlignment=Alignment.CenterVertically) {
                    TextButton({db.put("davStatus","等待同步");db.schedule()}){Text("立即同步")}
                    Spacer(Modifier.weight(1f))
                    TextButton({
                        db.vault.put("dav"+db.id,null)
                        listOf("davOn","davBase","davConflict","davBackup").forEach{db.put(it,null)}
                    }){Text("断开")}
                }
                if(auth?.optBoolean("books")==true && db.get("davBackup").isNotEmpty()) {
                    SettingDivider()
                    SettingRow("导入云端书签、批注与位置",onClick={message=runCatching {db.restore(db.obj("davBackup"));"已合并标记与位置"}.getOrDefault("备份格式或账号不匹配")})
                }
            }
        }
        SettingsSectionLabel("本地备份")
        SettingsCard {
            Column(Modifier.padding(12.dp)) {
                Text("本地 JSON 含书签、完整选文、笔记和位置。",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.padding(top=6.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    CompactAction("导出",onClick={export.launch("siwu-reader.json")})
                    CompactAction("导入",onClick={import.launch(arrayOf("application/json"))})
                }
            }
        }
        if(message!="")Text(message,fontSize=13.sp,color=MaterialTheme.colorScheme.primary)
    }
}
