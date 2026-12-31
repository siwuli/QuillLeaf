package cn.siwu.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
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
    onOpenDisplay: () -> Unit,
    onOpenMore: () -> Unit
) {
    val ink = config.optBoolean("ink") || LocalScreen.current.ink
    val touch = LocalUiSize.current.touch
    fun change(key: String, value: Any) =
        onChange(settings(JSONObject(config.toString()).put(key, value)))
    val light = config.getInt("light")
    val size = config.getInt("size")
    val tone = config.getInt("tone")
    val scroll = config.getBoolean("scroll")
    val auto = light < 0

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = touch)
                    .toggleable(value = auto, role = Role.Switch) {
                        change("light", if (it) -1 else 50)
                    }.padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("亮度", Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(
                    if (auto) "自动" else "$light%", Modifier.padding(end = 6.dp),
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Switch(checked = auto, onCheckedChange = null)
            }
            Slider(
                value = (if (auto) 50 else light).toFloat(),
                onValueChange = { if (!auto) change("light", it.roundToInt().coerceIn(2, 100)) },
                enabled = !auto,
                valueRange = 2f..100f,
                modifier = Modifier.fillMaxWidth().heightIn(min = touch).semantics {
                    contentDescription = "亮度"
                    stateDescription = if (auto) "自动" else "$light%"
                }
            )
        }

        // EPUB 字号只改变正文，与应用界面大小偏好相互独立。
        Row(
            Modifier.fillMaxWidth().heightIn(min = touch),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("字号", Modifier.widthIn(min = 42.dp), fontSize = 15.sp, fontWeight = FontWeight.Medium)
            IconButton(
                onClick = { change("size", (size - 1).coerceAtLeast(13)) },
                enabled = size > 13, modifier = Modifier.size(touch)
            ) { Icon(Icons.Outlined.Remove, "减小字号", Modifier.size(22.dp)) }
            Text(
                "$size", Modifier.widthIn(min = 44.dp).semantics { contentDescription = "当前字号 $size" },
                textAlign = TextAlign.Center, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold
            )
            IconButton(
                onClick = { change("size", (size + 1).coerceAtMost(42)) },
                enabled = size < 42, modifier = Modifier.size(touch)
            ) { Icon(Icons.Outlined.Add, "增大字号", Modifier.size(22.dp)) }
        }

        if (!ink) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = touch),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                THEME_ORDER.forEach { index ->
                    val selected = tone == index
                    val label = themeName(index)
                    Column(
                        Modifier.weight(1f).heightIn(min = touch)
                            .selectable(selected = selected, role = Role.RadioButton) { change("tone", index) }
                            .padding(vertical = 3.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(
                            Modifier.size(38.dp)
                                .border(
                                    if (selected) 2.dp else 1.dp,
                                    if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                    CircleShape
                                ).padding(3.dp)
                                .background(readingPaper(index), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            if (selected) Icon(
                                Icons.Outlined.Check, null, Modifier.size(18.dp),
                                tint = if (index == 2 || index == 4) Color.White else Color.Black
                            )
                        }
                        Text(
                            label, Modifier.padding(top = 2.dp), fontSize = 12.sp, maxLines = 1,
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
                if (canFlip && scroll) "滚动" else "分页",
                if (canFlip && scroll) Icons.Outlined.ViewAgenda else Icons.AutoMirrored.Outlined.MenuBook,
                if (canFlip) ({ change("scroll", !scroll) }) else null,
                describe = "翻页方式，当前${if (canFlip && scroll) "滚动" else "分页"}"
            )
            ShortcutTile("显示", Icons.Outlined.DisplaySettings, onOpenDisplay, "显示设置")
            ShortcutTile("更多", Icons.Outlined.Tune, onOpenMore, "更多设置")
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
    val touch = LocalUiSize.current.touch
    Column(
        Modifier.weight(1f).heightIn(min = touch)
            .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(12.dp))
            .then(
                if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick)
                    .semantics { contentDescription = describe }
                else Modifier.semantics { contentDescription = describe; disabled() }
            )
            .padding(horizontal = 6.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
    ) {
        Icon(
            icon, null, Modifier.size(22.dp),
            tint = if (onClick == null) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .55f) else MaterialTheme.colorScheme.primary
        )
        Text(
            label, Modifier.padding(top = 4.dp), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (onClick == null) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .55f) else MaterialTheme.colorScheme.onSurface
        )
    }
}
