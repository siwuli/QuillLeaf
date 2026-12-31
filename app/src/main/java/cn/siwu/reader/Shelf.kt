package cn.siwu.reader

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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

@Composable fun SettingsPage(db:Store,tick:Int,books:List<Book>,config:JSONObject,update:(JSONObject)->Unit,logout:()->Unit,uiSize:UiSize,onUiSize:(UiSize)->Unit,page:String,onPage:(String)->Unit) {
    val context=LocalContext.current
    val fontStore=remember{FontStore(context)}
    var confirmExit by remember { mutableStateOf(false) }
    if(page!="home") {
        key(page) {
            ReadingSettingsFlow(db,config,update,onBack={onPage("home")},startRoute=page)
        }
        return
    }
    val pending=remember(tick){db.keys("download:").size}
    val offline=remember(tick,books){books.filter{it.epub && db.file(it).isFile}}
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom=18.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        SettingsSectionLabel("阅读")
        SettingsCard {
            SettingRow("阅读设置","${themeName(config.getInt("tone"))} · ${config.getInt("size")}号",onClick={onPage("root")})
            SettingDivider()
            SettingRow("字体管理",fontLabel(config,fontStore),onClick={onPage("fonts")})
        }

        SettingsSectionLabel("同步与存储")
        SettingsCard {
            SettingRow("WebDAV 与备份",if(db.get("davOn")=="1")db.get("davStatus").ifBlank{"已开启"} else "未开启",onClick={onPage("dav")})
            SettingDivider()
            SettingRow("下载管理",if(pending>0)"$pending 个任务" else "无进行中任务",onClick={onPage("downloads")})
            SettingDivider()
            InfoRow("离线书籍","${offline.size} 本 · ${formatBytes(offline.sumOf{db.file(it).length()})}")
        }

        SettingsSectionLabel("界面")
        SettingsCard {
            Column(Modifier.padding(horizontal=14.dp,vertical=10.dp),verticalArrangement=Arrangement.spacedBy(7.dp)) {
                Text("界面大小",fontSize=15.sp,fontWeight=FontWeight.Medium)
                Choices(UiSize.entries.map{it.label},uiSize.ordinal){onUiSize(UiSize.entries[it])}
            }
        }

        SettingsSectionLabel("账号")
        SettingsCard {
            InfoRow("当前书库", if(db.standalone)"本地书库" else db.vault.get(db.id)?.str("user").orEmpty().ifBlank{"服务器账号"})
            SettingDivider()
            SettingRow(if(db.standalone)"切换到服务器" else "退出账号",onClick={if(db.standalone)logout() else confirmExit=true},error=!db.standalone)
        }
        Text(
            "${context.getString(R.string.app_name)} ${BuildConfig.VERSION_NAME}",
            Modifier.fillMaxWidth().padding(top=8.dp, bottom=4.dp),
            fontSize=12.sp, color=MaterialTheme.colorScheme.onSurfaceVariant, textAlign=TextAlign.Center
        )
    }
    if(confirmExit) AlertDialog(
        onDismissRequest={confirmExit=false},
        title={Text("退出账号？")},
        text={Text("退出后需重新登录，已下载的书仅原账号可见。")},
        confirmButton={TextButton({confirmExit=false;logout()}){Text("确认退出",color=MaterialTheme.colorScheme.error)}},
        dismissButton={TextButton({confirmExit=false}){Text("取消")}}
    )
}
fun containsVolume(title:String,volume:java.math.BigDecimal)=
    Regex("""(?<![\d.])\d+(?:\.\d+)?(?![\d.])""").findAll(title).any {it.value.toBigDecimal().compareTo(volume)==0}
fun localDate(instant:String)=runCatching {
    java.time.Instant.parse(instant).atZone(java.time.ZoneId.systemDefault())
        .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
}.getOrDefault("")
