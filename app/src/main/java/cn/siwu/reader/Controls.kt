package cn.siwu.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import kotlin.math.roundToInt

/** Indexed by the persisted tone value: 0 light, 1 warm, 2 dark, 3 eye-care, 4 pure black. */
val READING_PAPER = listOf(
    Color(0xFFFAFAF7), Color(0xFFF2E6CD), Color(0xFF18201C), Color(0xFFE3EFE0), Color(0xFF000000)
)

fun readingPaper(tone: Int): Color = READING_PAPER.getOrElse(tone) { READING_PAPER[0] }
fun readingToneText(tone: Int): Color = when (tone) {
    1 -> Color(0xFF463924)
    2 -> Color(0xFFE3EAE5)
    3 -> Color(0xFF24352B)
    4 -> Color(0xFFE3EAE5)
    else -> Color(0xFF202A25)
}

@Composable
fun QuickReadingControls(
    config: JSONObject,
    onChange: (JSONObject) -> Unit,
    onOpenTypography: () -> Unit,
    onOpenDisplay: () -> Unit,
    onOpenMore: () -> Unit
) {
    val ink = config.optBoolean("ink") || LocalScreen.current.ink
    fun change(key: String, value: Any) =
        onChange(settings(JSONObject(config.toString()).put(key, value)))
    val light = config.getInt("light")
    val size = config.getInt("size")
    val tone = config.getInt("tone")
    val scroll = config.getBoolean("scroll")

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        // 亮度：滑条即时预览，右侧保留明确的“跟随系统”状态。
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                if (light < 0) Icons.Outlined.BrightnessAuto else Icons.Outlined.Brightness6, null,
                Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Slider(
                value = (if (light < 0) 50 else light).toFloat(),
                onValueChange = { change("light", it.roundToInt().coerceIn(2, 100)) },
                valueRange = 2f..100f,
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp).semantics { contentDescription = "亮度" }
            )
            Text(
                if (light < 0) "系统" else "$light%", Modifier.widthIn(min = 38.dp),
                fontSize = 12.sp, textAlign = TextAlign.End, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FilterChip(
                selected = light < 0,
                onClick = { change("light", if (light < 0) 50 else -1) },
                label = { Text("跟随系统", fontSize = 12.sp) },
                leadingIcon = if (light < 0) ({ Icon(Icons.Outlined.Check, null, Modifier.size(15.dp)) }) else null,
                modifier = Modifier.padding(start = 4.dp)
            )
        }

        // EPUB 字号只改变正文，与应用界面大小偏好相互独立。
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { change("size", (size - 1).coerceAtLeast(13)) },
                enabled = size > 13, modifier = Modifier.size(48.dp)
            ) { Icon(Icons.Outlined.Remove, "减小字号") }
            Text(
                "$size", Modifier.widthIn(min = 38.dp), textAlign = TextAlign.Center,
                fontSize = 22.sp, fontWeight = FontWeight.SemiBold
            )
            IconButton(
                onClick = { change("size", (size + 1).coerceAtMost(42)) },
                enabled = size < 42, modifier = Modifier.size(48.dp)
            ) { Icon(Icons.Outlined.Add, "增大字号") }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onOpenTypography) {
                Icon(Icons.Outlined.TextFields, null, Modifier.size(18.dp))
                Text("字体与间距", Modifier.padding(start = 4.dp), fontSize = 13.sp, maxLines = 1)
            }
        }

        if (!ink) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                THEME_ORDER.forEach { index ->
                    val selected = tone == index
                    val label = themeName(index)
                    Column(
                        Modifier.weight(1f).selectable(selected = selected, role = Role.RadioButton) { change("tone", index) }
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            Modifier.size(46.dp)
                                .border(
                                    if (selected) 2.dp else 1.dp,
                                    if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                    CircleShape
                                ).padding(4.dp)
                                .background(readingPaper(index), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            if (selected) Icon(
                                Icons.Outlined.Check, null, Modifier.size(18.dp),
                                tint = if (index == 2 || index == 4) Color.White else Color.Black
                            )
                        }
                        Text(
                            label, Modifier.padding(top = 2.dp), fontSize = 11.sp,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                }
            }
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val canFlip = !ink
            ShortcutTile(
                if (canFlip && scroll) "翻页·滚动" else "翻页·分页",
                if (canFlip && scroll) Icons.Outlined.ViewAgenda else Icons.AutoMirrored.Outlined.MenuBook,
                if (canFlip) ({ change("scroll", !scroll) }) else null,
                describe = "翻页方式，当前${if (canFlip && scroll) "滚动" else "分页"}"
            )
            ShortcutTile("显示设置", Icons.Outlined.DisplaySettings, onOpenDisplay, "显示设置")
            ShortcutTile("更多设置", Icons.Outlined.Tune, onOpenMore, "更多设置")
        }
    }
}

@Composable
private fun RowScope.ShortcutTile(
    label: String,
    icon: ImageVector,
    onClick: (() -> Unit)?,
    describe: String = label
) {
    Column(
        Modifier.weight(1f).heightIn(min = 58.dp)
            .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(14.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .semantics { contentDescription = describe }
            .padding(horizontal = 4.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
    ) {
        Icon(
            icon, null, Modifier.size(20.dp),
            tint = if (onClick == null) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .5f) else MaterialTheme.colorScheme.primary
        )
        Text(
            label, Modifier.padding(top = 3.dp), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (onClick == null) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .5f) else MaterialTheme.colorScheme.onSurface
        )
    }
}
