package cn.siwu.reader

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import org.json.JSONObject

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.text.style.TextOverflow

@Composable fun DownloadAction(db:Store,b:Book,state:String,read:(Book)->Unit,label:Boolean=false) {
    val icon=when(state) {
        "已下载"->Icons.Outlined.OfflinePin
        "重试"->Icons.Outlined.Refresh
        "继续下载"->Icons.Outlined.PlayArrow
        "下载"->Icons.Outlined.Download
        else->Icons.Outlined.PauseCircle
    }
    val text=if(state.downloading())"$state · 暂停" else state
    Row(Modifier.heightIn(min=44.dp).widthIn(min=44.dp).clickable {
        when {state.downloading()->db.pause(b);state=="已下载"->read(b);else->db.request(listOf(b))}
    },verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Center) {
        Icon(icon,text,Modifier.size(21.dp),tint=MaterialTheme.colorScheme.primary)
        if(label) Text(if(state.downloading())"暂停" else state,Modifier.padding(start=4.dp),fontSize=13.sp,color=MaterialTheme.colorScheme.primary)
    }
}

@Composable fun Volumes(db:Store,books:List<Book>,tick:Int,offline:Boolean,modifier:Modifier,read:(Book)->Unit) {
    val positions=remember(books,tick){books.associateWith {db.position(it)}}
    val states=remember(books,tick){books.associateWith {db.status(it)}}
    val pending=books.filter {it.epub && states[it] in listOf("下载","继续下载","重试")}
    val latest=books.filter {it.epub && it.hasHistory(positions.getValue(it))}.maxByOrNull {positions.getValue(it).time}
    val first=books.firstOrNull {it.epub && !it.hasHistory(positions.getValue(it))}
    var picking by remember {mutableStateOf(false)}
    var chosen by remember {mutableStateOf(setOf<String>())}
    val download=pending.filter {it.key in chosen}
    BackHandler(picking) {picking=false}
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            if(picking) {
                TextButton({picking=false}){Text("取消")}
                TextButton({chosen=if(download.size==pending.size) emptySet() else pending.map {it.key}.toSet()}) {
                    Text(if(download.size==pending.size)"清空" else "全选")
                }
                Spacer(Modifier.weight(1f))
                Button({db.request(download);picking=false},enabled=download.isNotEmpty()){Text("下载 ${download.size} 卷")}
            } else {
                Text("${books.size} 卷",Modifier.weight(1f),fontSize=14.sp)
                if(!offline && latest!=null)TextButton({read(latest)}){Text("续读")}
                if(!offline && first!=null)TextButton({read(first)}){Text(if(latest==null)"开始阅读" else "首个未读")}
                if(pending.isNotEmpty()) TextButton({chosen=emptySet();picking=true}){Text("选卷下载")}
            }
        }
        LazyColumn {
            items(books,key={it.key}){b->
                val p=positions.getValue(b)
                val state=states.getValue(b)
                val allowed=b in pending
                val checked=b.key in chosen
                fun choose(){chosen=if(checked) chosen-b.key else chosen+b.key}
                Row(Modifier.fillMaxWidth().clickable(enabled=b.epub && (!picking || allowed)){
                    if(picking)choose() else read(b)
                }.padding(vertical=9.dp),verticalAlignment=Alignment.CenterVertically) {
                    Box(Modifier.width(52.dp)){Cover(db,b,LocalScreen.current.ink)}
                    Column(Modifier.weight(1f).padding(horizontal=14.dp),verticalArrangement=Arrangement.spacedBy(5.dp)) {
                        Text(b.title,maxLines=2,fontWeight=FontWeight.SemiBold,overflow=TextOverflow.Ellipsis)
                        val volume=b.volume.takeUnless {b.number!=null && containsVolume(b.title,b.number)}.orEmpty()
                        val progress=if(b.hasHistory(p))"%.1f%%".format(p.percent) else "未读"
                        val hint=if(!b.epub)"非 EPUB" else if(state=="下载")progress else "$progress  ·  $state"
                        Text(listOf(volume,hint).filter(String::isNotBlank).joinToString("  ·  "),fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if(picking)Checkbox(checked && allowed,{choose()},enabled=allowed)
                    else if(b.epub)DownloadAction(db,b,state,read)
                }
            }
        }
    }
}

@Composable fun SettingsPage(db:Store,tick:Int,books:List<Book>,logout:()->Unit) {
    var page by remember { mutableIntStateOf(0) }
    var confirm by remember {mutableStateOf(false)}
    BackHandler(page!=0 || confirm){if(confirm)confirm=false else page=0}
    Choices(listOf("通用","同步与备份"),page){page=it}
    Spacer(Modifier.height(16.dp))
    if(page==1) {
        DavPanel(db,tick)
        return
    }
    Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(11.dp)) {
        Text(if(db.standalone)"本地书库" else db.vault.get(db.id)?.str("user").orEmpty(),fontSize=19.sp,fontWeight=FontWeight.Bold)
        if(!db.standalone) {
            val summary=remember(tick,books){
                val positions=books.map {db.obj("pos:"+it.key)}
                val conflicts=positions.count {it.has("conflict")}
                val local=positions.count {it.has("local")} - conflicts
                listOfNotNull(if(local>0)"$local 本待上传" else null,if(conflicts>0)"$conflicts 本进度冲突" else null).joinToString("  ·  ").ifBlank {"无待上传进度"}
            }
            Text(summary,fontSize=14.sp)
        }
        HorizontalDivider()
        DeviceControls()
        HorizontalDivider()
        if(confirm) {
            Text("退出后需重新登录，已下载的书仅原账号可见。")
            Row {
                TextButton({confirm=false}){Text("取消")}
                TextButton(logout){Text("确认退出")}
            }
        } else TextButton({if(db.standalone)logout() else confirm=true}){Text(if(db.standalone)"切换到服务器" else "退出账号")}
    }
}
fun containsVolume(title:String,volume:java.math.BigDecimal)=
    Regex("""(?<![\d.])\d+(?:\.\d+)?(?![\d.])""").findAll(title).any {it.value.toBigDecimal().compareTo(volume)==0}
fun localDate(instant:String)=runCatching {
    java.time.Instant.parse(instant).atZone(java.time.ZoneId.systemDefault())
        .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
}.getOrDefault("")
