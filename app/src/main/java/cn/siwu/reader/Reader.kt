package cn.siwu.reader

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.runtime.saveable.rememberSaveable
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
import android.view.KeyEvent
import android.webkit.*
import android.annotation.SuppressLint
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.io.ByteArrayInputStream

fun settings(source:JSONObject):JSONObject = JSONObject().apply {
    fun number(k:String,default:Int,min:Int,max:Int) { put(k,source.optInt(k,default).coerceIn(min,max)) }
    number("tone",0,0,2)
    number("font",0,0,3)
    number("size",20,13,42)
    number("height",18,0,30)
    number("space",0,0,24)
    number("edge",24,8,48)
    number("zone",30,15,40)
    number("light",-1,-1,100)
    for(k in listOf("scroll","bold","vertical","keys","reverse")) put(k,source.optBoolean(k,false))
}
class Messenger(private val view:WebView,private val receive:(String,JSONObject)->Unit) {
    @JavascriptInterface fun post(raw:String) {
        if(raw.length>2_000_000) return
        view.post { runCatching {
            val message=JSONObject(raw)
            receive(message.getString("type"),message)
        } }
    }
}
@SuppressLint("SetJavaScriptEnabled")
fun engine(ctx:Context,file:File,receive:(String,JSONObject)->Unit):WebView = WebView(ctx).apply {
    layoutParams=android.view.ViewGroup.LayoutParams(-1,-1)
    settings.javaScriptEnabled=true
    settings.allowFileAccess=false
    settings.allowContentAccess=false
    settings.blockNetworkLoads=true
    settings.cacheMode=WebSettings.LOAD_NO_CACHE
    settings.domStorageEnabled=false
    settings.mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
    setBackgroundColor(android.graphics.Color.TRANSPARENT)
    webChromeClient=object:WebChromeClient() {
        override fun onConsoleMessage(msg:ConsoleMessage):Boolean {
            if(BuildConfig.DEBUG && msg.messageLevel()==ConsoleMessage.MessageLevel.ERROR)
                android.util.Log.e("SiwuEngine","阅读脚本异常，行号 "+msg.lineNumber())
            return true
        }
    }
    webViewClient=object:WebViewClient() {
        override fun shouldOverrideUrlLoading(v:WebView,r:WebResourceRequest)=r.isForMainFrame || r.url.scheme!="blob"
        override fun shouldInterceptRequest(v:WebView,r:WebResourceRequest):WebResourceResponse {
            val path=r.url.path.orEmpty().removePrefix("/")
            if(r.url.scheme=="https" && r.url.host=="reader.invalid" && r.method=="GET") {
                if(path=="book.epub") return WebResourceResponse("application/epub+zip",null,file.inputStream())
                if(path=="index.html" || path=="reader.js" || path.matches(Regex("foliate/(vendor/)?[a-z-]+[.]js"))) {
                    runCatching { return WebResourceResponse(if(path.endsWith("js")) "text/javascript" else "text/html","utf-8",ctx.assets.open(path)) }
                }
            }
            return WebResourceResponse("text/plain","utf-8",403,"Blocked",emptyMap(),ByteArrayInputStream(byteArrayOf()))
        }
    }
    addJavascriptInterface(Messenger(this,receive),"Siwu")

    loadUrl("https://reader.invalid/index.html")
}
@Composable fun Reader(db:Store,b:Book,initial:Position,config:JSONObject,update:(JSONObject)->Unit,exit:()->Unit) {
    val activity=androidx.activity.compose.LocalActivity.current as MainActivity
    val ink=config.getBoolean("ink")
    val screen=LocalScreen.current
    var view by remember { mutableStateOf<WebView?>(null) }
    var panel by rememberSaveable { mutableStateOf("") }
    var removal by remember {mutableStateOf<JSONObject?>(null)}
    var draftText by rememberSaveable {mutableStateOf<String?>(null)}
    val draft=remember(draftText) {draftText?.let {JSONObject(it)}}
    val live=remember(config,draft){ JSONObject((draft?:config).toString()).put("ink",ink) }
    val latest by rememberUpdatedState(config)
    var place by remember { mutableStateOf(initial.json()) }
    var toc by remember { mutableStateOf(JSONArray()) }
    var results by remember { mutableStateOf(JSONArray()) }
    var marks by remember { mutableStateOf(db.list("marks:"+b.key)) }
    var selection by remember { mutableStateOf<JSONObject?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var drag by remember { mutableStateOf<Float?>(null) }
    fun command(type:String,arg:Any) {
        view?.evaluateJavascript("window.reader?.("+JSONObject.quote(type)+","+(if(arg is String) JSONObject.quote(arg) else arg.toString())+")",null)
    }
    fun finish(accept:Boolean) {
        val edited=draftText?.let{JSONObject(it)}
        if(accept && edited!=null && settings(latest).toString()!=edited.toString()) update(edited)
        draftText=null
        panel=""
    }
    fun changeMarks(items:List<JSONObject>) {
        marks=JSONArray(items)
        db.put("marks:"+b.key,marks)
        if(db.get("davOn")=="1") db.schedule()
        command("marks",marks)
    }
    fun handle(type:String,msg:JSONObject) {
        when(type) {
            "boot" -> command("start",JSONObject().put("config",config).put("location",initial.json().apply {
                val anchor=db.obj("anchor:"+b.key)
                if(initial.cfi==anchor.str("cfi")) put("signature",anchor.str("signature")).put("page",anchor.str("page"))
            }).put("bookmarks",marks))
            "ready" -> { loading=false;db.put("opened",b.key) }
            "place" -> {
                place=msg.getJSONObject("value")
                if(place.optBoolean("save")) {
                    val section=place.str("section")
                    view?.let {screen.completed(it,b.key+":"+section+":"+place.str("page"),place.optBoolean("chapterChanged"),place.optBoolean("picture"))}
                    db.put("anchor:"+b.key,place)
                    db.save(b,Position.parse(place))
                }
            }
            "selection" -> selection=msg.optJSONObject("value")
            "toc" -> toc=msg.getJSONArray("value")
            "bar" -> if(panel=="排版")finish(false) else panel=if(panel=="") "main" else ""
            "results" -> {results=msg.getJSONArray("value");searching=false}
            "error" -> {error="阅读引擎未能完成操作";loading=false;searching=false}
        }
    }
    fun back() {
        if(removal!=null) { removal=null;return }
        when(panel) { "排版"->finish(false); "" -> exit(); "main" -> panel=""; else -> panel="main" }
    }
    BackHandler { back() }
    val window=activity.window
    DisposableEffect(Unit) {
        val controller=WindowCompat.getInsetsController(window,window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        val original=window.callback
        val callback=object:android.view.Window.Callback by original {
            override fun dispatchKeyEvent(event:KeyEvent):Boolean =
                activity.handleTurn(event) || original.dispatchKeyEvent(event)
        }
        window.callback=callback
        onDispose {
            activity.turnKey=null
            if(window.callback===callback) window.callback=original
            controller.show(WindowInsetsCompat.Type.systemBars())
            window.attributes=window.attributes.apply { screenBrightness=-1f }
            view?.apply { stopLoading(); removeJavascriptInterface("Siwu"); destroy() }
        }
    }
    LaunchedEffect(live,loading) {
        if(!loading) command("config",live)
    }
    LaunchedEffect(live,panel) {
        val light=live.getInt("light")
        window.attributes=window.attributes.apply { screenBrightness=if(light<0) -1f else light.coerceAtLeast(2)/100f }
        activity.turnKey=if(live.getBoolean("keys") && panel=="") ({forward->command("turn",forward)}) else null
    }
    LaunchedEffect(Unit) { delay(15000);if(loading) {error="打开超时，请检查 EPUB 和系统 WebView";loading=false} }
    val paper=if(ink) Color.White else listOf(Color(0xFFFCFBF7),Color(0xFFF2E6CD),Color(0xFF171A1B))[live.getInt("tone")]
    Box(Modifier.fillMaxSize().background(paper)) {
        AndroidView(factory={ctx->engine(ctx,db.file(b),::handle).also {view=it}},modifier=Modifier.fillMaxSize())
        if(loading) Text("正在排版…",Modifier.align(Alignment.Center))
        if(panel=="" && !loading && error.isEmpty()) {
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal=18.dp),horizontalArrangement=Arrangement.SpaceBetween) {
                val color=if(ink) Color.Black else if(config.getInt("tone")==2) Color.LightGray else Color.DarkGray
                Text(place.str("name"),Modifier.weight(1f),fontSize=10.sp,lineHeight=14.sp,maxLines=1,color=color)
                Text(place.str("page")+"   "+("%.1f%%".format(place.optDouble("percentage",0.0))),fontSize=10.sp,lineHeight=14.sp,color=color)
            }
            selection?.let { mark ->
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val y=mark.optDouble("bottom",0.5).toFloat().coerceIn(0f,1f)
                    val top=mark.optDouble("top",0.5).toFloat().coerceIn(0f,1f)
                    val dy=if(y<.74f)maxHeight*y+34.dp else maxHeight*top-108.dp
                    Button({changeMarks(marks.objects()+mark);selection=null},Modifier.align(Alignment.TopCenter).offset(y=dy.coerceIn(0.dp,(maxHeight-56.dp).coerceAtLeast(0.dp)))) {Text("划线")}
                }
            }
        }
        if(error!="") Surface(Modifier.align(Alignment.Center)) {
            Column(Modifier.padding(24.dp)) {Text(error);TextButton(exit){Text("返回书库")}}
        }
        if(panel!="") {
            Surface(Modifier.fillMaxWidth().align(Alignment.TopCenter)) {
                Row(Modifier.height(56.dp).padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically) {
                    IconButton({if(panel=="排版") finish(true);exit()}){Icon(Icons.AutoMirrored.Outlined.ArrowBack,"退出阅读")}
                    Column(Modifier.weight(1f)) {
                        Text(place.str("name").ifBlank {b.title},fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
                        Text(b.title,maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    val cfi=place.str("cfi")
                    val existing=marks.objects().find { it.str("href")==cfi && !it.optBoolean("highlight") }
                    IconButton({
                        if(existing==null) changeMarks(marks.objects()+JSONObject().put("name",place.str("name")+" · "+("%.1f%%".format(place.optDouble("percentage")))).put("href",cfi))
                        else removal=existing
                    },enabled=cfi.isNotEmpty() && panel!="排版") {
                        Icon(if(existing==null) Icons.Outlined.BookmarkBorder else Icons.Filled.Bookmark,if(existing==null)"添加书签" else "移除书签")
                    }
                    IconButton({if(panel=="排版")finish(true); panel="更多"}) {Icon(Icons.Outlined.MoreHoriz,"更多")}
                }
            }
            val height=when(panel) {"main"->Modifier.height(135.dp);"排版"->Modifier.fillMaxHeight(.47f);"更多"->Modifier.heightIn(max=300.dp);else->Modifier.fillMaxHeight(.59f)}
            Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth().then(height),
                shape=RoundedCornerShape(topStart=18.dp,topEnd=18.dp)) {
                Column(Modifier.padding(horizontal=16.dp,vertical=6.dp)) {
                    Box(Modifier.align(Alignment.CenterHorizontally).width(32.dp).height(3.dp)
                        .background(MaterialTheme.colorScheme.outline,RoundedCornerShape(3.dp)))
                    if(panel=="main") {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text(place.str("page").ifBlank {"全书进度"},Modifier.widthIn(min=48.dp),fontSize=13.sp)
                            Slider(drag ?: place.optDouble("percentage",0.0).toFloat(),{drag=it},Modifier.weight(1f).padding(horizontal=10.dp),valueRange=0f..100f,
                                onValueChangeFinished={drag?.let {command("fraction",it/100f)};drag=null;panel=""})
                            Text("%.1f%%".format(drag ?: place.optDouble("percentage").toFloat()),fontSize=13.sp)
                        }
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceAround) {
                            listOf("目录" to Icons.AutoMirrored.Outlined.List,"排版" to Icons.Outlined.TextFields,"搜索" to Icons.Outlined.Search).forEach { (name,icon)->
                                Column(Modifier.weight(1f).clickable {panel=name}.padding(vertical=4.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                                    Icon(icon,null);Text(name,fontSize=13.sp)
                                }
                            }
                        }
                    } else if(panel=="排版") {
                        Controls(live,{draftText=it.toString()},{finish(false)},{finish(true)})
                    } else if(panel=="更多") {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            Row(verticalAlignment=Alignment.CenterVertically) {
                                Text("阅读设备",Modifier.weight(1f),fontWeight=FontWeight.SemiBold)
                                TextButton({panel=""}){Text("完成")}
                            }
                            DeviceControls()
                        }
                    } else {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            if(panel=="搜索") Text("搜索全书",Modifier.weight(1f),fontWeight=FontWeight.SemiBold)
                            else Box(Modifier.weight(1f)) {
                                val tabs=listOf("目录","书签","划线")
                                Choices(tabs,tabs.indexOf(panel)){panel=tabs[it]}
                            }
                            TextButton({panel=""}){Text("完成")}
                        }
                        if(panel=="搜索") Row(verticalAlignment=Alignment.CenterVertically) {
                            OutlinedTextField(query,{query=it},Modifier.weight(1f),singleLine=true,placeholder={Text("输入关键词")})
                            TextButton({searching=true;command("search",query)},enabled=query.isNotBlank()&&!searching){Text(if(searching)"查找中" else "查找")}
                        }
                        val entries=when(panel) {
                            "目录"->toc.objects()
                            "搜索"->results.objects()
                            else->marks.objects().filter{it.optBoolean("highlight")==(panel=="划线")}
                        }
                        val current=if(panel=="目录") entries.indexOfFirst {it.str("name").trim()==place.str("name").trim()} else -1
                        key(panel) {
                            LazyColumn(state=rememberLazyListState((current-2).coerceAtLeast(0))) {
                                if(entries.isEmpty())item {Text(if(panel=="搜索")"暂无结果" else "暂无"+panel,Modifier.padding(18.dp))}
                                itemsIndexed(entries){index,item->
                                    Row(verticalAlignment=Alignment.CenterVertically) {
                                        if(index==current) Icon(Icons.Outlined.MenuBook,"当前章节",Modifier.size(20.dp),tint=MaterialTheme.colorScheme.primary)
                                        Text(item.str("name"),Modifier.weight(1f).clickable {command("jump",item.str("href"));panel=""}.padding(horizontal=10.dp,vertical=15.dp),
                                            fontWeight=if(index==current) FontWeight.Bold else FontWeight.Normal,maxLines=3,overflow=TextOverflow.Ellipsis)
                                        if(panel=="书签"||panel=="划线")IconButton({removal=item}){Icon(Icons.Outlined.MoreHoriz,"管理记录")}
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        removal?.let {target->
            Surface(Modifier.fillMaxWidth().align(Alignment.BottomCenter).border(1.dp,MaterialTheme.colorScheme.outline)) {
                Row(Modifier.padding(12.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text(if(target.optBoolean("highlight"))"移除这条划线？" else "移除此书签？",Modifier.weight(1f))
                    TextButton({removal=null}){Text("取消")}
                    TextButton({changeMarks(marks.objects().filterNot{it===target});removal=null}){Text("移除")}
                }
            }
        }
    }
}
