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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.saveable.rememberSaveable
import kotlin.math.roundToInt

@Composable fun Controls(config:JSONObject,preview:(JSONObject)->Unit,cancel:()->Unit,done:()->Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    fun change(k:String,v:Any) {
        preview(settings(JSONObject(config.toString()).put(k,v)))
    }
    @Composable fun adjust(label:String,key:String,range:IntRange,format:(Int)->String={it.toString()}) {
        val value=config.getInt(key)
        var dragging by remember(key){mutableStateOf<Float?>(null)}
        Row(Modifier.height(46.dp),verticalAlignment=Alignment.CenterVertically) {
            Text(label,Modifier.width(48.dp),fontSize=14.sp)
            Slider(dragging ?: value.toFloat(),{
                dragging=it
                if(!config.optBoolean("ink") && it.roundToInt()!=value)change(key,it.roundToInt())
            },Modifier.weight(1f).semantics {contentDescription=label},valueRange=range.first.toFloat()..range.last.toFloat(),
                onValueChangeFinished={dragging?.let{change(key,it.roundToInt())};dragging=null})
            Text(format(dragging?.roundToInt()?:value),Modifier.widthIn(min=48.dp).padding(start=9.dp),fontSize=13.sp)
        }
    }
    @Composable fun toggle(label:String,key:String) {
        val selected=config.optBoolean(key)
        Row(Modifier.fillMaxWidth().clickable {change(key,!selected)}.heightIn(min=44.dp),verticalAlignment=Alignment.CenterVertically) {
            Text(label,Modifier.weight(1f),fontSize=15.sp)
            Icon(if(selected)Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,if(selected)"已开启" else "关闭",
                tint=MaterialTheme.colorScheme.primary)
        }
    }
    Row(Modifier.height(48.dp),verticalAlignment=Alignment.CenterVertically) {
        TextButton(cancel,contentPadding=PaddingValues(2.dp),modifier=Modifier.width(44.dp)){Text("取消")}
        Box(Modifier.weight(1f).padding(horizontal=4.dp)){Choices(listOf("排版","外观","翻页"),tab){tab=it}}
        TextButton(done,contentPadding=PaddingValues(2.dp),modifier=Modifier.width(44.dp)){Text("完成")}
    }
    key(tab) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            when(tab) {
                0->{
                    Choices(listOf("原书","衬线","黑体","等宽"),config.getInt("font")){change("font",it)}
                    adjust("字号","size",13..42)
                    adjust("行高","height",10..30){if(it<=10)"原书" else "%.1f".format(it/10.0)}
                    adjust("边距","edge",8..48)
                    adjust("段距","space",0..24){if(it==0)"原书" else "%.1f".format(it/10.0)}
                    toggle("加粗","bold")
                    toggle("竖排","vertical")
                }
                1->{
                    if(!config.optBoolean("ink")) Row(Modifier.padding(vertical=10.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        listOf(Color(0xFFFCFBF7),Color(0xFFF2E6CD),Color(0xFF171A1B)).forEachIndexed {i,color->
                            val selected=config.getInt("tone")==i
                            val shape=RoundedCornerShape(14.dp)
                            Box(Modifier.weight(1f).height(52.dp).background(color,shape).border(if(selected) 2.dp else 1.dp,
                                if(selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,shape).clickable {change("tone",i)},contentAlignment=Alignment.Center) {
                                Text(listOf("素白","暖纸","夜间")[i],color=if(i==2)Color.White else Color.Black)
                            }
                        }
                    }
                    adjust("亮度","light",-1..100){if(it<0)"系统" else "$it%"}
                    Text("水墨屏与全刷可在「更多」中设置",fontSize=13.sp,modifier=Modifier.padding(vertical=8.dp))
                }
                else->{
                    if(!config.optBoolean("ink"))Choices(listOf("分页","连续滚动"),if(config.optBoolean("scroll"))1 else 0){change("scroll",it==1)}
                    adjust("触区","zone",15..40){"$it%"}
                    toggle("交换左右点击","reverse")
                    toggle("音量键与翻页键","keys")
                }
            }
        }
    }
}
