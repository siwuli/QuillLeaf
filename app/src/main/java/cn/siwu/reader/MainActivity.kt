package cn.siwu.reader

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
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
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.font.FontFamily
import android.graphics.BitmapFactory

@OptIn(ExperimentalMaterial3Api::class)
class MainActivity:ComponentActivity() {
    var turnKey:((Boolean)->Unit)?=null
    fun handleTurn(event:KeyEvent):Boolean {
        val turn=turnKey ?: return false
        val forward=when(event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_DOWN,KeyEvent.KEYCODE_PAGE_DOWN -> true
            KeyEvent.KEYCODE_VOLUME_UP,KeyEvent.KEYCODE_PAGE_UP -> false
            else -> return false
        }
        if(event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0) turn(forward)
        return true
    }
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val prefs=getSharedPreferences("session",MODE_PRIVATE)
        setContent {
            var id by remember { mutableStateOf(prefs.getString("active",null)) }
            var reading by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
            val db=id?.let {Store.of(this,it)}
            val screen=remember { ScreenPolicy(applicationContext) }
            var stored by remember(id) { mutableStateOf(settings(db?.obj("config") ?: JSONObject())) }
            if(db!=null) {
                val revision by db.changes.collectAsState()
                LaunchedEffect(revision) {
                    val fresh=settings(db.obj("config"))
                    if(stored.toString()!=fresh.toString()) stored=fresh
                }
            }
            val ink=screen.ink
            val config=remember(stored,ink){JSONObject(stored.toString()).put("ink",ink)}
            val dark=config.getInt("tone")==2 || (isSystemInDarkTheme() && config.getInt("tone")==0)
            val colors=when {
                ink->lightColorScheme(primary=Color.Black,onPrimary=Color.White,background=Color.White,surface=Color.White,onBackground=Color.Black,onSurface=Color.Black,onSurfaceVariant=Color.Black,outline=Color.Black,outlineVariant=Color.Black,secondaryContainer=Color.White,surfaceVariant=Color.White,error=Color.Black,secondary=Color.Black)
                dark->darkColorScheme(primary=Color(0xFFC4D8C8),background=Color(0xFF161C19),surface=Color(0xFF1B221F))
                else->lightColorScheme(primary=Color(0xFF315F50),background=Color(0xFFF9F9F5),surface=Color(0xFFF9F9F5),onSurface=Color(0xFF202A25),onBackground=Color(0xFF202A25),secondaryContainer=Color(0xFFE2EBE4))
            }
            fun update(next:JSONObject) {
                stored=settings(next)
                db?.configure(stored)
            }
            fun session(newId:String?) {
                reading=null
                prefs.edit().putString("active",newId).apply()
                id=newId
            }
            CompositionLocalProvider(LocalScreen provides screen, LocalRippleConfiguration provides if(ink) null else LocalRippleConfiguration.current) {
            MaterialTheme(colorScheme=colors) {
                Surface(Modifier.fillMaxSize(),color=colors.background) {
                    key(id) {
                        if(db==null) Login(::session)
                        else if(reading!=null) {
                            val book=remember(reading){Book(JSONObject(reading!!))}
                            val initial=remember(book){db.position(book)}
                            Reader(db,book,initial,config,::update){reading=null}
                        } else Library(db,config,::update,{reading=it.raw.toString()}) {
                            synchronized(Api::class.java){ db.vault.put(db.id,null) }
                            db.vault.put("dav"+db.id,null)
                            db.put("davOn",null)
                            session(null)
                        }
                    }
                }
            }
            }
        }
    }
}
fun Exception.explain()=when(this) {
    is Failure -> message.orEmpty()
    is IllegalArgumentException -> "请检查地址和输入内容"
    is java.io.IOException -> "无法连接服务器，仍可离线阅读"
    else -> "服务器响应异常，请检查版本与地址"
}
@Composable fun Login(done:(String)->Unit) {
    var host by remember {mutableStateOf("")}
    var name by remember {mutableStateOf("")}
    var pass by remember {mutableStateOf("")}
    var busy by remember {mutableStateOf(false)}
    var error by remember {mutableStateOf("")}
    val scope=rememberCoroutineScope()
    val ctx=LocalContext.current
    Box(Modifier.safeDrawingPadding().fillMaxSize().imePadding().verticalScroll(rememberScrollState()),contentAlignment=Alignment.Center) {
        Column(Modifier.widthIn(max=460.dp).fillMaxWidth().padding(30.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
            Text("S I W U    /    R E A D E R",color=MaterialTheme.colorScheme.primary,fontWeight=FontWeight.Bold,fontSize=12.sp)
            Text("连接书库",fontSize=32.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.padding(bottom=16.dp))
            OutlinedTextField(host,{host=it},Modifier.fillMaxWidth(),label={Text("Grimmory 地址")},placeholder={Text("https://")},singleLine=true)
            OutlinedTextField(name,{name=it},Modifier.fillMaxWidth(),label={Text("用户名")},singleLine=true)
            OutlinedTextField(pass,{pass=it},Modifier.fillMaxWidth(),label={Text("密码")},visualTransformation=PasswordVisualTransformation(),singleLine=true)
            if(error!="") Text(error,color=MaterialTheme.colorScheme.error)
            Button({
                busy=true
                scope.launch {
                    try {
                        val id=withContext(Dispatchers.IO){Api.login(Vault(ctx),host,name,pass)}
                        pass=""
                        done(id)
                    } catch(e:Exception){error=e.explain()} finally {busy=false}
                }
            },Modifier.fillMaxWidth().height(52.dp),enabled=!busy&&host.isNotBlank()&&name.isNotBlank()&&pass.isNotEmpty()) {
                Text(if(busy)"连接中…" else "登录",fontSize=16.sp)
            }
            TextButton({done(localId)},Modifier.fillMaxWidth(),enabled=!busy){Text("本地阅读")}
        }
    }
}
@Composable fun Cover(db:Store,b:Book,ink:Boolean) {
    val bitmap by produceState<android.graphics.Bitmap?>(null,db,b.cover) {
        if(db.standalone) return@produceState
        value=withContext(Dispatchers.IO) {
            val file=File(db.dir,b.cover)
            runCatching {
                if(!file.exists()) db.api.call("/media/book/${b.id}/thumbnail") { c ->
                    val data=c.inputStream.use {input->
                        val out=java.io.ByteArrayOutputStream()
                        val buf=ByteArray(8192)
                        while(true) {
                            val n=input.read(buf)
                            if(n<0)break
                            out.write(buf,0,n)
                            require(out.size()<8388608)
                        }
                        out.toByteArray()
                    }
                    val bounds=BitmapFactory.Options().apply {inJustDecodeBounds=true}
                    BitmapFactory.decodeByteArray(data,0,data.size,bounds)
                    require(bounds.outWidth in 1..4000 && bounds.outHeight in 1..4000)
                    file.writeBytes(data)
                }
                BitmapFactory.decodeFile(file.path)
            }.getOrNull()
        }
    }
    Box(Modifier.fillMaxWidth().aspectRatio(.705f).clip(RoundedCornerShape(5.dp))
        .background(MaterialTheme.colorScheme.secondaryContainer).then(if(ink)Modifier.border(1.dp,Color.Black) else Modifier),contentAlignment=Alignment.Center) {
        val img=bitmap
        if(img!=null) Image(img.asImageBitmap(),b.title,Modifier.fillMaxSize(),contentScale=ContentScale.Crop,
            colorFilter=if(ink)ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) else null)
        else Text(b.title.take(14),Modifier.padding(12.dp),fontFamily=FontFamily.Serif,maxLines=4)
    }
}
@Composable fun Library(db:Store,config:JSONObject,update:(JSONObject)->Unit,open:(Book)->Unit,logout:()->Unit) {
    val ink=config.getBoolean("ink")
    val scope=rememberCoroutineScope()
    val tick by db.changes.collectAsState()
    var books by remember { mutableStateOf(db.catalog()) }
    var section by remember {mutableIntStateOf(0)}
    var tab by remember {mutableIntStateOf(if(db.standalone) 1 else 0)}
    var group by remember {mutableStateOf("")}
    var query by remember {mutableStateOf("")}
    var msg by remember {mutableStateOf("")}
    var busy by remember {mutableStateOf(false)}
    var conflict by remember {mutableStateOf<Book?>(null)}
    var prefs by remember {mutableStateOf(false)}
    val picker=androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) {uri->
        if(uri!=null) scope.launch {
            try {
                val book=withContext(Dispatchers.IO){db.importEpub(uri)}
                books=db.catalog()
                db.schedule()
                open(book)
            } catch(e:Exception) {msg="无法导入，请检查 EPUB 的格式和大小"}
        }
    }
    var offline by remember { mutableStateOf(false) }
    var target by remember(db,section,tab,group,prefs,query) {mutableStateOf<String?>(null)}
    val activity=LocalContext.current as MainActivity
    DisposableEffect(activity,db,section,tab,group,prefs,query) {
        val observer=LifecycleEventObserver {_,event->if(event==Lifecycle.Event.ON_PAUSE)target=null}
        activity.lifecycle.addObserver(observer)
        onDispose {activity.lifecycle.removeObserver(observer)}
    }
    fun refresh() {
        if(db.standalone) {books=db.catalog();db.schedule();return}
        if(busy)return
        busy=true
        msg=""
        scope.launch {
            try {books=withContext(Dispatchers.IO){db.refresh()};offline=false}
            catch(e:Exception){offline=true;msg=e.explain()} finally {busy=false}
        }
    }
    LaunchedEffect(db) { refresh();db.schedule();if(db.keys("queue:").isNotEmpty())db.schedule(true) }
    fun read(b:Book) {
        if(!b.epub)return
        val state=db.status(b)
        if(target==b.key && state.downloading()) {target=null;db.pause(b);return}
        target=b.key
        if(state!="已下载" && !state.downloading()) db.request(listOf(b))
    }
    val requested=books.firstOrNull {it.key==target}
    val status=if(tick>=0)requested?.let {db.status(it)} else null
    LaunchedEffect(target,status,requested?.key) {
        val b=requested ?: run {target=null;return@LaunchedEffect}
        if(status?.downloading()==true)return@LaunchedEffect
        if(status!="已下载") {
            target=null
            if(status=="重试")msg="下载失败，请重试"
            return@LaunchedEffect
        }
        if(!db.standalone && !offline) withContext(Dispatchers.IO){runCatching {db.sync(b)}}
        if(target==b.key && activity.lifecycle.currentState==Lifecycle.State.RESUMED &&
            activity.getSharedPreferences("session",Context.MODE_PRIVATE).getString("active",null)==db.id &&
            books.any {it.key==b.key} && db.file(b).isFile) {
            target=null
            if(db.obj("pos:"+b.key).has("conflict")) conflict=b else open(b)
        }
    }
    conflict?.let {b->
        val remote=db.obj("pos:"+b.key).getJSONObject("conflict")
        if(ink) {
            BackHandler { conflict=null }
            Box(Modifier.fillMaxSize().safeDrawingPadding().background(Color.White),contentAlignment=Alignment.Center) {
                Column(Modifier.widthIn(max=450.dp).padding(28.dp).border(2.dp,Color.Black).padding(20.dp),
                    verticalArrangement=Arrangement.spacedBy(16.dp)) {
                    Text("两端进度不同",fontSize=23.sp,fontWeight=FontWeight.Bold)
                    Text(b.title,maxLines=2)
                    OutlinedButton({db.resolve(b,false);conflict=null;open(b)},Modifier.fillMaxWidth()) {
                        Text("从服务器续读   %.1f%%".format(remote.optDouble("percentage")))
                    }
                    OutlinedButton({db.resolve(b,true);conflict=null;open(b)},Modifier.fillMaxWidth()) {
                        Text("保留本机   %.1f%%".format(db.position(b).percent))
                    }
                    TextButton({conflict=null}){Text("稍后决定")}
                }
            }
            return
        }
        AlertDialog(onDismissRequest={conflict=null},title={Text("两端进度不同")},text={Text("本机 %.1f%%   ·   服务器 %.1f%%".format(db.position(b).percent,remote.optDouble("percentage")))},
            confirmButton={TextButton({db.resolve(b,false);conflict=null;open(b)}){Text("从服务器续读")}},
            dismissButton={TextButton({db.resolve(b,true);conflict=null;open(b)}){Text("保留本机")}})
    }
    BackHandler(enabled=prefs||group!=""||section!=0) {
        when {prefs->prefs=false;group!=""->group="";else->section=0}
    }
    val sections=listOf("首页","书库","离线")
    val tabs=listOf("系列","单卷","作者","书架","分类","标签")
    val selected=remember(books,query,tab,group,section,tick) {
        books.filter { it.matches(query.trim()) && (section!=2 || db.status(it)!="下载") &&
            (group.isEmpty() || group in it.groups(tab)) }.sortedWith(volumeOrder)
    }
    Column(Modifier.safeDrawingPadding().fillMaxSize().padding(horizontal=18.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically) {
            if(group!="" || prefs) IconButton({if(prefs)prefs=false else group=""}){Icon(Icons.AutoMirrored.Outlined.ArrowBack,"返回")}
            Text(if(prefs)"设置" else group.ifEmpty { sections[section] },Modifier.weight(1f),fontSize=25.sp,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
            if(!prefs) {
                if(db.standalone) TextButton({picker.launch(arrayOf("application/epub+zip","application/octet-stream"))}) {Text("导入")}
                else IconButton({refresh()},enabled=!busy){Icon(Icons.Outlined.Refresh,if(busy)"更新中" else "刷新")}
                IconButton({prefs=true}){Icon(Icons.Outlined.Settings,"设置")}
            }
        }
        if(prefs) {
            Text(if(db.standalone)"本地书库" else db.vault.get(db.id)?.str("user").orEmpty())
            DeviceControls()
            TextButton(logout){Text(if(db.standalone)"切换到服务器" else "退出账号")}
            DavPanel(db,tick)
            return@Column
        }
        if(msg!="") Text(msg,Modifier.padding(vertical=5.dp),color=MaterialTheme.colorScheme.primary)
        if(section==1 && group=="") {
            OutlinedTextField(query,{query=it},Modifier.fillMaxWidth(),placeholder={Text("搜索书名、作者、分类")},singleLine=true,shape=RoundedCornerShape(16.dp))
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                tabs.forEachIndexed {i,t->Text(t,Modifier.clickable {tab=i}.padding(vertical=14.dp,horizontal=3.dp),
                    fontSize=15.sp,fontWeight=if(tab==i) FontWeight.Bold else FontWeight.Normal,
                    color=if(tab==i)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    textDecoration=if(tab==i)androidx.compose.ui.text.style.TextDecoration.Underline else null)}
            }
        }
        if(group!="") {
            val pending=selected.filter {it.epub && db.status(it) in listOf("下载","继续下载","重试")}
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text("${selected.size} 卷",Modifier.weight(1f))
                if(pending.isNotEmpty())TextButton({db.request(pending.take(10))}){Text("下载前 ${minOf(10,pending.size)} 卷")}
            }
        }
        if(section==2)Text("已用 %.2f MB".format(books.sumOf {db.file(it).length()}/1048576.0),Modifier.padding(bottom=12.dp))
        val grouping=section==1 && tab!=1 && group==""
        val groups=if(grouping||section==0)selected.flatMap {b->b.groups(if(section==0)0 else tab).map {it to b}}.groupBy({it.first},{it.second}) else emptyMap()
        if(section==0) Home(db,books,groups,tick,offline,busy,target,Modifier.weight(1f),::read) {
            tab=0;group=it;section=1;query=""
        } else
        key(section,tab,group) {
            LazyVerticalGrid(GridCells.Adaptive(98.dp),Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(13.dp),horizontalArrangement=Arrangement.spacedBy(13.dp)) {
                items(groups.entries.toList()) { (name,volumes)->
                    Column(Modifier.clickable {if(section==0) tab=0;section=1;group=name}) {
                        Cover(db,volumes.first(),ink)
                        Text(name,Modifier.padding(top=7.dp),fontWeight=FontWeight.Medium,maxLines=2,overflow=TextOverflow.Ellipsis,fontSize=14.sp,lineHeight=19.sp)
                        Text("${volumes.size} 卷",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if(!grouping) items(selected,key={it.key}) {b->
                    val state=db.status(b)
                    Column {
                        Column(Modifier.clickable {if(b.epub)read(b)}) {
                            Cover(db,b,ink)
                            Text(b.title,Modifier.padding(top=6.dp),fontSize=14.sp,lineHeight=19.sp,maxLines=2,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.Medium)
                            if(b.volume!="")Text(b.volume,fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if(b.epub) {
                            val active=state in listOf("排队中","下载中","等待重试")
                            Text(if(active)"$state · 暂停" else if(state=="已下载")"阅读" else state,
                                Modifier.fillMaxWidth().clickable {when {active->db.pause(b);state=="已下载"->read(b);else->db.request(listOf(b))}}.padding(vertical=10.dp),
                                color=MaterialTheme.colorScheme.primary,fontWeight=FontWeight.Bold,fontSize=13.sp)
                        }
                    }
                }
                if(!busy && (selected.isEmpty() || grouping && groups.isEmpty())) item(span={GridItemSpan(maxLineSpan)}) {Text(if(section==2)"暂无离线书籍" else if(books.isEmpty())"书库为空" else "没有匹配的书籍",Modifier.padding(vertical=24.dp))}
            }
        }
        HorizontalDivider()
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceAround) {
            sections.forEachIndexed {i,title->
                val color=if(i==section)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                Column(Modifier.weight(1f).clickable {target=null;section=i;group="";query=""}.padding(vertical=7.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                    Box(Modifier.width(52.dp).height(28.dp).background(if(i==section)MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,RoundedCornerShape(18.dp)),contentAlignment=Alignment.Center) {
                        Icon(listOf(Icons.Outlined.Home,Icons.Outlined.MenuBook,Icons.Outlined.Download)[i],null,Modifier.size(22.dp),tint=color)
                    }
                    Text(title,fontSize=12.sp,color=color,fontWeight=if(i==section)FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
    }
}
