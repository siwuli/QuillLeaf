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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import org.json.JSONObject
import android.os.Build
import android.content.Context
import android.view.View

enum class InkMode(val label:String) { AUTO("自动"), ON("开启"), OFF("关闭") }
enum class Capability { SYSTEM, BOOX }
fun interface EpdRefreshController { fun full(view:View):Boolean }

fun isBoox(maker:String,brand:String) =
    listOf(maker,brand).any {it.trim().lowercase() in setOf("onyx","onyx international","boox","onyx boox")}
fun detectedInk(maker:String,brand:String,model:String) =
    isBoox(maker,brand) || (maker.equals("Boyue",true) && model.startsWith("T61",true)) ||
    (maker.equals("Hisense",true) && model.uppercase() in setOf("HISENSE A9","HISENSE TOUCH","HISENSE A5"))
fun inkEnabled(mode:InkMode,detected:Boolean) = mode==InkMode.ON || (mode==InkMode.AUTO && detected)

class PageRefresh {
    private var last=""
    private var pages=0
    fun reset() { pages=0 }
    fun complete(page:String,enabled:Boolean,interval:Int,force:Boolean,full:()->Boolean) {
        if(page.isBlank() || page==last) return
        last=page
        if(!enabled || interval==0) { reset();return }
        pages++
        if((force || pages>=interval) && full()) reset()
    }
}

private fun adapter():EpdRefreshController? {
    if(!isBoox(Build.MANUFACTURER,Build.BRAND)) return null
    return runCatching {
        val pkg="com.onyx.android.sdk.api.device.epd."
        val mode=Class.forName(pkg+"UpdateMode")
        val gc=mode.getField("GC").get(null)
        val method=Class.forName(pkg+"EpdController").getMethod("invalidate",View::class.java,mode)
        check(java.lang.reflect.Modifier.isStatic(method.modifiers))
        EpdRefreshController {view -> runCatching { method.invoke(null,view,gc)!=false }.getOrDefault(false) }
    }.getOrNull()
}

class ScreenPolicy(ctx:Context) {
    private val prefs=ctx.getSharedPreferences("display",Context.MODE_PRIVATE)
    private val hardware=adapter()
    private val detected=detectedInk(Build.MANUFACTURER,Build.BRAND,Build.MODEL)
    private val counter=PageRefresh()
    var capability by mutableStateOf(if(hardware==null) Capability.SYSTEM else Capability.BOOX)
        private set
    var mode by mutableStateOf(InkMode.entries.getOrElse(prefs.getInt("mode",0)){InkMode.AUTO})
        private set
    var interval by mutableIntStateOf(prefs.getInt("interval",10))
        private set
    var chapter by mutableStateOf(prefs.getBoolean("chapter",false))
        private set
    var picture by mutableStateOf(prefs.getBoolean("picture",false))
        private set
    val ink get()=inkEnabled(mode,detected)
    val supported get()=ink && capability==Capability.BOOX
    fun set(m:InkMode=mode,n:Int=interval,c:Boolean=chapter,p:Boolean=picture) {
        mode=m;interval=n;chapter=c;picture=p
        prefs.edit().putInt("mode",m.ordinal).putInt("interval",n).putBoolean("chapter",c).putBoolean("picture",p).apply()
        counter.reset()
    }
    fun full(view:View):Boolean {
        if(!supported || !view.isAttachedToWindow || !view.hasWindowFocus())return false
        if(hardware?.full(view)!=true) {capability=Capability.SYSTEM;return false}
        counter.reset()
        return true
    }
    fun completed(view:View,key:String,chapterChanged:Boolean,image:Boolean) {
        if(!supported) return
        view.postOnAnimation {
            if(view.isAttachedToWindow && view.hasWindowFocus())
                counter.complete(key,supported,if(interval<0)10 else interval,chapterChanged && chapter || image && picture){full(view)}
        }
    }
}
val LocalScreen=staticCompositionLocalOf<ScreenPolicy> { error("Missing screen policy") }

@Composable fun Choices(labels:List<String>,selected:Int,choose:(Int)->Unit) {
    val ink=LocalScreen.current.ink
    val touch=LocalUiSize.current.touch
    Row(Modifier.fillMaxWidth().background(if(ink) Color.White else MaterialTheme.colorScheme.surfaceContainer,RoundedCornerShape(12.dp)).padding(4.dp),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
        labels.forEachIndexed { i,label ->
            val active=selected==i
            val shape=RoundedCornerShape(10.dp)
            Column(Modifier.weight(1f).heightIn(min=touch)
                .background(if(active)MaterialTheme.colorScheme.primary else Color.Transparent,shape)
                .then(if(ink) Modifier.border(1.dp,Color.Black,shape) else Modifier)
                .selectable(selected=active,role=Role.Tab){if(!active)choose(i)}
                .padding(horizontal=4.dp,vertical=6.dp),
                horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                Text(label,fontSize=13.sp,fontWeight=if(active) FontWeight.SemiBold else FontWeight.Normal,
                    color=if(active)MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                if(active) Box(Modifier.padding(top=3.dp).width(16.dp).height(2.dp).background(MaterialTheme.colorScheme.onPrimary,RoundedCornerShape(1.dp)))
            }
        }
    }
}
@Composable fun DeviceControls() {
    val policy=LocalScreen.current
    val view=androidx.compose.ui.platform.LocalView.current
    SettingsCard {
        InfoRow(
            "水墨显示",
            when {
                !policy.ink -> "彩色显示"
                policy.supported -> "BOOX 硬件刷新"
                else -> "系统控制刷新"
            }
        )
        if (policy.ink && !policy.supported) {
            SettingDivider()
            InfoRow("通用全刷参数", "10 页（无专用硬件接口，不执行硬件全刷）")
        }
        SettingDivider()
        ChoiceSettingRow("水墨模式", InkMode.entries.map { it.label }, policy.mode.ordinal) {
            policy.set(m = InkMode.entries[it])
        }
        if (policy.supported) {
            SettingDivider()
            val values = listOf(-1, 0, 1, 3, 5, 10)
            ChoiceSettingRow("全刷间隔", listOf("自动", "系统", "1", "3", "5", "10"), values.indexOf(policy.interval)) {
                policy.set(n = values[it])
            }
            SettingDivider()
            SettingRow("立即全刷", onClick = { policy.full(view) })
            if (policy.interval != 0) {
                SettingDivider()
                SwitchRow("换章全刷", policy.chapter) { policy.set(c = it) }
                SettingDivider()
                SwitchRow("插图全刷", policy.picture) { policy.set(p = it) }
            }
        }
    }
}
