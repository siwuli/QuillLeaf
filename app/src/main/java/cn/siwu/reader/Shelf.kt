package cn.siwu.reader

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import org.json.JSONObject

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.text.style.TextOverflow

@Composable fun DownloadAction(db:Store,b:Book,state:String,modifier:Modifier=Modifier) {
    val touch=LocalUiSize.current.touch
    when(state) {
        "已下载" -> Box(modifier.size(touch),contentAlignment=Alignment.Center) {
            Icon(Icons.Outlined.OfflinePin,"已下载，可离线阅读",Modifier.size(22.dp),tint=MaterialTheme.colorScheme.primary)
        }
        "未缓存" -> Box(modifier.size(touch),contentAlignment=Alignment.Center) {
            Icon(Icons.Outlined.CloudOff,"未缓存",Modifier.size(22.dp),tint=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        else -> {
            val (icon,description)=when(state) {
                "重试"->Icons.Outlined.Refresh to "重试下载"
                "继续下载"->Icons.Outlined.PlayArrow to "继续下载"
                "下载"->Icons.Outlined.Download to "下载"
                else->Icons.Outlined.PauseCircle to "暂停下载"
            }
            IconButton({
                if(state.downloading())db.pause(b) else db.request(listOf(b))
            },modifier.size(touch)) {
                Icon(icon,description,Modifier.size(22.dp),tint=MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable fun Volumes(db:Store,books:List<Book>,tick:Int,offlinePage:Boolean,networkOffline:Boolean,modifier:Modifier,read:(Book)->Unit) {
    val touch=LocalUiSize.current.touch
    val ink=LocalScreen.current.ink
    val positions=remember(books,tick){books.associateWith {db.position(it)}}
    val states=remember(books,tick){books.associateWith {db.status(it)}}
    val pending=books.filter {it.epub && states[it] in listOf("下载","继续下载","重试")}
    val latest=books.filter {it.epub && it.hasHistory(positions.getValue(it))}.maxByOrNull {positions.getValue(it).time}
    val first=books.firstOrNull {it.epub && !it.hasHistory(positions.getValue(it))}
    var picking by remember {mutableStateOf(false)}
    var chosen by remember {mutableStateOf(setOf<String>())}
    val download=pending.filter {it.key in chosen}
    val listState=rememberLazyListState()
    BackHandler(picking) {picking=false}
    LaunchedEffect(networkOffline){if(networkOffline)picking=false}
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().heightIn(min=touch),verticalAlignment=Alignment.CenterVertically) {
            if(picking) {
                TextButton({picking=false}){Text("取消")}
                TextButton({chosen=if(download.size==pending.size) emptySet() else pending.map {it.key}.toSet()}) {
                    Text(if(download.size==pending.size)"清空" else "全选")
                }
                Spacer(Modifier.weight(1f))
                Button({db.request(download);picking=false},enabled=download.isNotEmpty()){Text("下载 ${download.size}")}
            } else {
                Text("${books.size} 卷",Modifier.weight(1f),fontSize=14.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                if(!offlinePage && !networkOffline) {
                    val main=latest ?: first
                    if(main!=null) TextButton({read(main)},Modifier.heightIn(min=touch)) {
                        Text(if(latest!=null)"续读" else "开始",fontSize=14.sp)
                    }
                    if(pending.isNotEmpty()) TextButton({chosen=emptySet();picking=true},Modifier.heightIn(min=touch)) {
                        Text("选卷",fontSize=14.sp)
                    }
                }
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(),state=listState) {
            items(books,key={it.key}){b->
                val p=positions.getValue(b)
                val realState=states.getValue(b)
                val state=if(networkOffline && realState!="已下载") "未缓存" else realState
                val allowed=b in pending
                val checked=b.key in chosen
                val canRead=b.epub && (!networkOffline || realState=="已下载")
                fun choose(){chosen=if(checked) chosen-b.key else chosen+b.key}
                Row(Modifier.fillMaxWidth().then(
                    if(picking) Modifier.selectable(selected=checked && allowed,enabled=allowed,role=Role.Checkbox){choose()}
                    else Modifier.clickable(enabled=canRead,onClickLabel="阅读"){read(b)}
                ).padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
                    Box(Modifier.width(52.dp)){Cover(db,b,ink)}
                    Column(Modifier.weight(1f).padding(horizontal=12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        Text(b.title,fontSize=15.sp,lineHeight=20.sp,maxLines=2,fontWeight=FontWeight.SemiBold,overflow=TextOverflow.Ellipsis)
                        val volume=b.volume.takeUnless {b.number!=null && containsVolume(b.title,b.number)}.orEmpty()
                        val progress=if(b.hasHistory(p))"%.1f%%".format(p.percent) else "未读"
                        val stateText=when {
                            !b.epub -> "非 EPUB"
                            state=="未缓存" -> "未缓存"
                            state=="已下载" -> "已下载"
                            state.downloading() || state=="继续下载" || state=="重试" -> state
                            else -> null
                        }
                        val meta=listOf(volume,if(b.epub)progress else "",stateText.orEmpty()).filter(String::isNotBlank).joinToString(" · ")
                        Text(meta,fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                    if(picking)Checkbox(checked && allowed,null,enabled=allowed)
                    else if(b.epub)DownloadAction(db,b,state)
                }
            }
        }
    }
}

@Composable fun SettingsPage(db:Store,tick:Int,books:List<Book>,config:JSONObject,update:(JSONObject)->Unit,logout:()->Unit,uiSize:UiSize,onUiSize:(UiSize)->Unit,page:String,onPage:(String)->Unit) {
    val context=LocalContext.current
    val fontStore=remember{FontStore(context)}
    if(page!="home") {
        key(page) {
            ReadingSettingsFlow(db,config,update,onBack={onPage("home")},startRoute=page,onLogout=logout)
        }
        return
    }
    val pending=remember(tick){db.keys("download:").size}
    val offline=remember(tick,books){books.filter{it.epub && db.file(it).isFile}}
    val hand=config.optString("hand",if(config.optBoolean("oneHand",false))"right" else "off")
    val animation=turnAnimationName(config.optInt("turnAnim",0))
    val pageMode=if(config.getBoolean("scroll"))"连续滚动" else "分页"
    val gesture=when(hand){"left"->"左手单手";"right"->"右手单手";else->"默认触区"}
    val account=if(db.standalone)"本地书库"
        else db.vault.get(db.id)?.str("user").orEmpty().ifBlank{"服务器账号"}
    val downloadSummary=if(pending>0)"$pending 个任务 · 离线 ${offline.size} 本"
        else "离线 ${offline.size} 本 · ${formatBytes(offline.sumOf{db.file(it).length()})}"
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom=18.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        SettingsSectionLabel("阅读")
        SettingsCard {
            SettingRow("阅读设置","$pageMode · $animation · $gesture",onClick={onPage("root")})
            SettingDivider()
            SettingRow("字体管理",fontLabel(config,fontStore),onClick={onPage("fonts")})
        }

        SettingsSectionLabel("书库与下载")
        SettingsCard {
            SettingRow("下载与离线",downloadSummary,onClick={onPage("downloads")})
        }

        SettingsSectionLabel("同步与服务器")
        SettingsCard {
            SettingRow("WebDAV 与备份",if(db.get("davOn")=="1")db.get("davStatus").ifBlank{"已开启"} else "未开启",onClick={onPage("dav")})
            SettingDivider()
            SettingRow("Grimmory 账号",account,onClick={onPage("account")})
        }

        SettingsSectionLabel("外观")
        SettingsCard {
            Column(Modifier.padding(horizontal=14.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text("界面大小",fontSize=15.sp,fontWeight=FontWeight.Medium)
                Choices(UiSize.entries.map{it.label},uiSize.ordinal){onUiSize(UiSize.entries[it])}
            }
        }

        SettingsSectionLabel("关于与诊断")
        SettingsCard {
            InfoRow("版本","${context.getString(R.string.app_name)} ${BuildConfig.VERSION_NAME}")
            SettingDivider()
            SettingRow("设备诊断","翻页计时、设备与按键",onClick={onPage("diagnostics")})
        }
    }
}
fun containsVolume(title:String,volume:java.math.BigDecimal)=
    Regex("""(?<![\d.])\d+(?:\.\d+)?(?![\d.])""").findAll(title).any {it.value.toBigDecimal().compareTo(volume)==0}
fun localDate(instant:String)=runCatching {
    java.time.Instant.parse(instant).atZone(java.time.ZoneId.systemDefault())
        .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
}.getOrDefault("")
