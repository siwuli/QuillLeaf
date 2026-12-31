package cn.siwu.reader

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.*
import org.json.JSONObject
import kotlin.math.roundToInt

internal data class ToolOffset(val x: Int, val y: Int)
internal fun toolOffset(w: Int,h: Int,bw: Int,bh: Int,avoid: Int,rect: JSONObject): ToolOffset {
    val top = (rect.optDouble("top",0.0)*h).roundToInt()
    val bottom = (rect.optDouble("bottom",1.0)*h).roundToInt()
    val left = (rect.optDouble("left",0.0)*w).roundToInt()
    val right = (rect.optDouble("right",1.0)*w).roundToInt()
    var x = (rect.optDouble("x",.5)*w).roundToInt()-bw/2
    var y = (top+bottom-bh)/2
    when {
        rect.optBoolean("vertical") && left >= bw+avoid -> x = left-bw-avoid
        rect.optBoolean("vertical") && w-right >= bw+avoid -> x = right+avoid
        top >= bh+avoid -> y = top-bh-avoid
        h-bottom >= bh+avoid -> y = bottom+avoid
        else -> y = if (top>h-bottom) 0 else h-bh
    }
    return ToolOffset(x.coerceIn(0,(w-bw).coerceAtLeast(0)), y.coerceIn(0,(h-bh).coerceAtLeast(0)))
}

@Composable
internal fun AnnotationTools(
    book: String, rect: JSONObject, records: List<JSONObject>, ink: Boolean,
    onSave: (JSONObject)->Unit, onDelete: (JSONObject)->Unit,
    onNote: (JSONObject)->Unit, dismiss: ()->Unit
) {
    val ids = rect.optJSONArray("ids")
    val hits = records.filter { item -> item.optBoolean("highlight") && if(ids == null)
        item.str("href") == rect.str("href") else (0 until ids.length()).any { ids.optString(it)==item.str("id") } }
    var chosen by remember(rect) { mutableIntStateOf(if(hits.size>1) -1 else 0) }
    val existing = hits.getOrNull(chosen)
    val context = LocalContext.current
    val touch = LocalUiSize.current.touch
    val full = if (existing != null && hits.size>1) existing.str("quote").ifBlank { existing.str("name") }
        else rect.str("text").ifBlank { existing?.str("quote").orEmpty() }
    val href = existing?.str("href") ?: rect.str("href")
    var color by remember(rect,chosen) { mutableIntStateOf(existing?.optInt("color",0) ?: 0) }
    fun make(style: String) = identified(book,JSONObject(existing?.toString() ?: "{}")
        .put("href",href).put("style",style).put("highlight",true).put("color",color)
        .put("name",full.take(100)).put("quote",full))
    Layout(modifier=Modifier.fillMaxSize(), content = {
        Surface(Modifier.widthIn(max=380.dp).border(1.dp,MaterialTheme.colorScheme.outline,RoundedCornerShape(14.dp)),
            shape=RoundedCornerShape(14.dp),color=MaterialTheme.colorScheme.surface) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal=4.dp)) {
                if (chosen < 0) {
                    hits.forEachIndexed { i,m -> Text(m.str("name"),Modifier.fillMaxWidth().heightIn(min=touch)
                        .clickable { chosen=i }.padding(10.dp),maxLines=2) }
                } else {
                    @Composable fun RowScope.action(label:String, click:()->Unit) {
                        Box(Modifier.weight(1f).heightIn(min=touch).clickable(role=Role.Button,onClick=click),
                            contentAlignment=Alignment.Center) { Text(label,fontSize=14.sp) }
                    }
                    Row(Modifier.fillMaxWidth()) {
                        action("复制") {
                            runCatching {
                                context.getSystemService(ClipboardManager::class.java)
                                    .setPrimaryClip(ClipData.newPlainText("QuillLeaf", full))
                            }.onSuccess { dismiss() }.onFailure {
                                Toast.makeText(context,"无法复制选文",Toast.LENGTH_SHORT).show()
                            }
                        }
                        action("划线") { onSave(make("underline")) }
                        action("高亮") { onSave(make("highlight")) }
                        action("笔记") { onNote(make(existing?.str("style").orEmpty().ifBlank { "highlight" })) }
                        action("取消",dismiss)
                    }
                    if (!ink || existing!=null) {
                        HorizontalDivider()
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                            if (!ink) {
                                val names = listOf("琥珀","青绿","蓝色","玫红")
                                listOf(0xffd79213,0xff369567,0xff337ccc,0xffd24d67).forEachIndexed { i,tint ->
                                    Box(Modifier.weight(1f).heightIn(min=touch).clickable(
                                        onClickLabel=names[i], role=Role.RadioButton) {
                                        color=i
                                        if(existing!=null) onSave(make(existing.str("style").ifBlank{"highlight"}))
                                    },contentAlignment=Alignment.Center) {
                                        Box(Modifier.size(26.dp).background(Color(tint),androidx.compose.foundation.shape.CircleShape),
                                            contentAlignment=Alignment.Center) {
                                            if(color==i) Text("✓",color=Color.White)
                                        }
                                    }
                                }
                            }
                            if (existing!=null) action("移除") { onDelete(existing) }
                        }
                    }
                    if(existing!=null && existing.str("note").isNotEmpty())
                        Text(existing.str("note"),Modifier.padding(8.dp),maxLines=2,fontSize=13.sp)
                }
            }
        }
    }) { children,c ->
        val child=children.single().measure(c.copy(minWidth=0,minHeight=0,maxWidth=(c.maxWidth-12.dp.roundToPx()).coerceAtLeast(1)))
        val offset=toolOffset(c.maxWidth,c.maxHeight,child.width,child.height,32.dp.roundToPx(),rect)
        layout(c.maxWidth,c.maxHeight) { child.place(offset.x,offset.y) }
    }
}

@Composable internal fun NoteEditor(item:JSONObject,save:(JSONObject)->Unit,close:()->Unit) {
    var text by remember(item) { mutableStateOf(item.str("note")) }
    var confirm by remember { mutableStateOf(false) }
    fun cancel() { if (text==item.str("note") || confirm) close() else confirm=true }
    AlertDialog(onDismissRequest=::cancel,title={Text(if(confirm)"放弃修改？" else "笔记")},
        text={Column {
            Text(item.str("name"),maxLines=2,fontSize=14.sp)
            OutlinedTextField(text,{ if(it.length<=16000) { text=it;confirm=false } },
                Modifier.fillMaxWidth(),minLines=3,maxLines=7,label={Text("记录想法")})
        }},confirmButton={TextButton({save(JSONObject(item.toString()).put("note",text))}){Text("保存")}},
        dismissButton={TextButton(::cancel){Text(if(confirm)"放弃" else "取消")}})
}
