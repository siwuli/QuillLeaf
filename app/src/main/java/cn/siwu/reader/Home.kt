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

import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.ui.text.style.TextOverflow

private val inFlight=setOf("排队中","下载中","等待重试")
fun String.downloading()=this in inFlight
fun Book.hasHistory(p:Position)=p.time.isNotBlank() || p.cfi.isNotBlank() || p.percent>0

@Composable fun Home(db:Store,books:List<Book>,groups:Map<String,List<Book>>,tick:Int,offline:Boolean,
    busy:Boolean,target:String?,modifier:Modifier,read:(Book)->Unit,series:(String)->Unit) {
    val ink=LocalScreen.current.ink
    val colors=MaterialTheme.colorScheme
    val available=remember(books,tick,offline) {
        val epub=books.filter {it.epub}
        if(offline)epub.filter {db.file(it).isFile}.ifEmpty {epub} else epub
    }
    val opened=remember(tick){db.get("opened")}
    val hero=remember(available,tick) {
        val positions=available.map {it to db.position(it)}
        positions.filter {it.first.hasHistory(it.second)}.maxByOrNull {it.second.time}?.first
            ?: available.firstOrNull {it.key==opened} ?: available.minWithOrNull(volumeOrder)
    }
    val newest=remember(books,hero){books.filter {it.epub && it!=hero}.sortedByDescending {it.added}}
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val columns=(maxWidth.value/104).toInt().coerceIn(3,7)
        LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=20.dp)) {
            if(hero==null && !busy) item {Text(if(books.isEmpty())"书库为空" else "暂无 EPUB",Modifier.padding(vertical=28.dp))}
            if(hero!=null) item {
                val p=db.position(hero)
                val history=hero.hasHistory(p)
                val chapter=db.obj("anchor:"+hero.key).takeIf {it.str("cfi")==p.cfi}?.str("name").orEmpty()
                val state=db.status(hero)
                val action=when {
                    target==hero.key->if(state.downloading())"正在下载 · 暂停" else "正在打开…"
                    state=="已下载"->if(history)"继续阅读" else "开始阅读"
                    state=="重试"->"重试下载"
                    history->"下载并续读"
                    else->"下载并阅读"
                }
                val shape=RoundedCornerShape(18.dp)
                Row(Modifier.fillMaxWidth().background(colors.secondaryContainer,shape).then(if(ink)Modifier.border(1.dp,Color.Black,shape) else Modifier)
                    .clickable {read(hero)}.padding(16.dp),verticalAlignment=Alignment.CenterVertically) {
                    Box(Modifier.width(88.dp)){Cover(db,hero,ink)}
                    Column(Modifier.padding(start=16.dp),verticalArrangement=Arrangement.spacedBy(5.dp)) {
                        Text(hero.title,fontSize=18.sp,lineHeight=24.sp,maxLines=2,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.Bold)
                        Text(if(history)listOf(chapter,"%.1f%%".format(p.percent)).filter(String::isNotBlank).joinToString("  ·  ")
                            else hero.authors.joinToString().ifBlank{hero.series},fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                        if(history) Box(Modifier.fillMaxWidth().height(3.dp).background(if(ink) Color.White else colors.outlineVariant)) {
                            Box(Modifier.fillMaxWidth((p.percent/100).toFloat()).fillMaxHeight().background(colors.primary))
                        }
                        Row(Modifier.padding(top=5.dp).background(colors.primary,RoundedCornerShape(24.dp)).padding(horizontal=14.dp,vertical=8.dp),
                            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                            Text(action,color=colors.onPrimary,fontWeight=FontWeight.Medium,fontSize=14.sp)
                            Icon(Icons.AutoMirrored.Outlined.ArrowForward,null,Modifier.size(16.dp),tint=colors.onPrimary)
                        }
                    }
                }
            }
            if(newest.isNotEmpty())item {
                Text("最近入库",Modifier.padding(top=24.dp,bottom=12.dp),fontSize=18.sp,fontWeight=FontWeight.Bold)
                Row(horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                    repeat(columns){i->
                        val b=newest.getOrNull(i)
                        if(b==null)Spacer(Modifier.weight(1f)) else Column(Modifier.weight(1f).clickable {read(b)}) {
                            Cover(db,b,ink)
                            Text(if(target==b.key)db.status(b) else b.title,Modifier.padding(top=6.dp),fontSize=14.sp,lineHeight=19.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            if(!db.standalone && groups.isNotEmpty()) {
                item {
                    Row(Modifier.padding(top=12.dp),verticalAlignment=Alignment.CenterVertically) {
                        Text("系列",Modifier.weight(1f),fontSize=18.sp,fontWeight=FontWeight.Bold)
                        TextButton({series("")}){Text("查看全部")}
                    }
                }
                items(groups.entries.take(3)){(title,volumes)->
                    Row(Modifier.fillMaxWidth().clickable {series(title)}.padding(vertical=7.dp),verticalAlignment=Alignment.CenterVertically) {
                        Box(Modifier.width(35.dp)){Cover(db,volumes.first(),ink)}
                        Text(title,Modifier.weight(1f).padding(horizontal=14.dp),maxLines=1,overflow=TextOverflow.Ellipsis)
                        Text("${volumes.size} 卷",fontSize=13.sp,color=colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}