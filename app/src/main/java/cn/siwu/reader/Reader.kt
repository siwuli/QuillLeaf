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
    var panel by remember { mutableStateOf("") }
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
            "ready" -> loading=false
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
            "bar" -> panel=if(panel=="") "main" else ""
            "results" -> {results=msg.getJSONArray("value");searching=false}
            "error" -> {error="阅读引擎未能完成操作";loading=false;searching=false}
        }
    }
    fun back() {
        when(panel) { "" -> exit(); "main" -> panel=""; else -> panel="main" }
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
    LaunchedEffect(config,panel) {
        val light=config.getInt("light")
        window.attributes=window.attributes.apply { screenBrightness=if(light<0) -1f else light.coerceAtLeast(2)/100f }
        activity.turnKey=if(config.getBoolean("keys") && panel=="") ({forward->command("turn",forward)}) else null
    }
    LaunchedEffect(Unit) { delay(15000);if(loading) {error="打开超时，请检查 EPUB 和系统 WebView";loading=false} }
    val paper=if(ink) Color.White else listOf(Color(0xFFFCFBF7),Color(0xFFF2E6CD),Color(0xFF171A1B))[config.getInt("tone")]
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
                Button({changeMarks(marks.objects()+mark);selection=null},Modifier.align(Alignment.BottomCenter).padding(28.dp)) {Text("高亮选文")}
            }
        }
        if(error!="") Surface(Modifier.align(Alignment.Center)) {
            Column(Modifier.padding(24.dp)) {Text(error);TextButton(exit){Text("返回书库")}}
        }
        if(panel!="") {
            Surface(Modifier.fillMaxWidth().align(Alignment.TopCenter)) {
                Row(Modifier.padding(6.dp),verticalAlignment=Alignment.CenterVertically) {
                    TextButton(exit){ Text("返回") }
                    Text(b.title,Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis)
                    val cfi=place.str("cfi")
                    val existing=marks.objects().find { it.str("href")==cfi && !it.optBoolean("highlight") }
                    TextButton({
                        if(existing==null) changeMarks(marks.objects()+JSONObject().put("name",place.str("name")+" · "+("%.1f%%".format(place.optDouble("percentage")))).put("href",cfi))
                        else changeMarks(marks.objects().filter { it.str("href")!=cfi })
                    },enabled=cfi.isNotEmpty()) {Text(if(existing==null) "加书签" else "取消书签")}
                }
            }
            Surface(Modifier.fillMaxWidth().align(Alignment.BottomCenter).then(if(panel=="main") Modifier.height(158.dp) else Modifier.fillMaxHeight(.61f))) {
                Column(Modifier.padding(horizontal=16.dp,vertical=6.dp)) {
                    if(panel=="main") {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text(place.str("name"),Modifier.weight(1f),maxLines=1)
                            Text("%.1f%%".format((drag ?: place.optDouble("percentage").toFloat())))
                        }
                        Slider(drag ?: place.optDouble("percentage",0.0).toFloat(),{drag=it},valueRange=0f..100f,
                            onValueChangeFinished={drag?.let {command("fraction",it/100f)};drag=null;panel=""})
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                            listOf("目录","书签","搜索","排版").forEach {name-> TextButton({panel=name}) {Text(name)} }
                        }
                    } else {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text(panel,Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                            TextButton({panel=""}) {Text("完成")}
                        }
                        if(panel=="排版") Controls(config) {next->update(next);command("config",next)}
                        else {
                            if(panel=="搜索") Row(verticalAlignment=Alignment.CenterVertically) {
                                OutlinedTextField(query,{query=it},Modifier.weight(1f),singleLine=true,placeholder={Text("搜索全书")})
                                TextButton({searching=true;command("search",query)},enabled=query.isNotBlank()&&!searching){Text(if(searching)"查找中" else "查找")}
                            }
                            val items=when(panel){"目录"->toc;"书签"->marks;else->results}.objects()
                            LazyColumn {
                                if(items.isEmpty()) item {Text(if(panel=="搜索")"暂无结果" else "暂无"+panel,Modifier.padding(16.dp))}
                                items(items) { item ->
                                    Row(verticalAlignment=Alignment.CenterVertically) {
                                        Text(item.str("name"),Modifier.weight(1f).clickable {command("jump",item.str("href"));panel=""}.padding(vertical=15.dp))
                                        if(panel=="书签") TextButton({changeMarks(items.filter { it!==item })}){Text("移除")}
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
@Composable fun Controls(config:JSONObject,update:(JSONObject)->Unit) {
    fun change(k:String,v:Any)=update(settings(JSONObject(config.toString()).put(k,v)))
    Column(Modifier.verticalScroll(rememberScrollState())) {
        @Composable fun step(label:String,key:String,inc:Int,display:List<String>?=null) {
            val value=config.getInt(key)
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(label,Modifier.weight(1f))
                TextButton({change(key,if(key=="height" && value<=11) 0 else value-inc)}){Text("−",fontSize=20.sp)}
                Text(display?.get(value) ?: when(key) {
                    "height","space" -> if(value==0)"原书" else "%.1f".format(value/10.0)
                    "light" -> if(value<0)"系统" else "$value%"
                    else -> value.toString()
                })
                TextButton({change(key,if(key=="height" && value==0) 11 else value+inc)}){Text("＋",fontSize=20.sp)}
            }
        }
        @Composable fun toggle(label:String,key:String) {
            val value=config.getBoolean(key)
            Row(Modifier.fillMaxWidth().clickable { change(key,!value) }.padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
                Text(label,Modifier.weight(1f));Text(if(value)"开启" else "关闭",Modifier.padding(8.dp),color=MaterialTheme.colorScheme.primary)
            }
        }
        DeviceControls()
        step("字号","size",1)
        if(!config.getBoolean("ink")) {step("纸张","tone",1,listOf("素白","暖纸","夜间"));toggle("连续滚动","scroll")}
        step("字体","font",1,listOf("原书","衬线","黑体","等宽"))
        toggle("加粗","bold")
        step("行高","height",1)
        step("段距","space",1)
        step("边距","edge",4)
        toggle("竖排","vertical")
        step("亮度","light",5)
        step("两侧触区 %","zone",5)
        toggle("交换左右点击","reverse")
        toggle("阅读时用音量键和翻页键","keys")
    }
}
