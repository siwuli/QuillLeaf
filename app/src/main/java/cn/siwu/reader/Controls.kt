package cn.siwu.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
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

/**
 * The in-reader Aa sheet. It owns only the five most-used reading controls;
 * every other reading option stays in the one reading-settings tree opened by
 * the gear row. All edits write the same portable settings object.
 */
@Composable
fun QuickReadingControls(
    config: JSONObject,
    onChange: (JSONObject) -> Unit
) {
    val context = LocalContext.current
    val fontStore = remember { FontStore(context) }
    val ink = config.optBoolean("ink") || LocalScreen.current.ink
    val touch = LocalUiSize.current.touch
    fun change(key: String, value: Any) =
        onChange(settings(JSONObject(config.toString()).put(key, value)))
    val light = config.getInt("light")
    val size = config.getInt("size")
    val height = config.getInt("height")
    val tone = config.getInt("tone")
    val auto = light < 0
    var fontsOpen by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = touch)
                .toggleable(value = auto, role = Role.Switch) {
                    change("light", if (it) -1 else 50)
                }.padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("亮度", Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(
                if (auto) "跟随系统" else "$light%", Modifier.padding(end = 6.dp),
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
                stateDescription = if (auto) "跟随系统" else "$light%"
            }
        )

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .55f))
        QuickStepperRow(
            "字号", "$size", touch,
            canDecrease = size > 13, canIncrease = size < 42,
            onDecrease = { change("size", (size - 1).coerceAtLeast(13)) },
            onIncrease = { change("size", (size + 1).coerceAtMost(42)) },
            describeValue = "当前字号 $size"
        )
        QuickStepperRow(
            "行距", if (height <= 10) "原书" else "%.1f".format(height / 10.0), touch,
            canDecrease = height > 10, canIncrease = height < 30,
            onDecrease = { change("height", (height - 1).coerceIn(10, 30)) },
            onIncrease = { change("height", (height + 1).coerceIn(10, 30)) },
            describeValue = if (height <= 10) "行距原书" else "行距 %.1f".format(height / 10.0)
        )

        Row(
            Modifier.fillMaxWidth().heightIn(min = touch)
                .clickable(role = Role.Button) { fontsOpen = !fontsOpen }
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("字体", Modifier.widthIn(min = 42.dp), fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(
                fontLabel(config, fontStore), Modifier.weight(1f), fontSize = 14.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Icon(
                if (fontsOpen) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null,
                Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (fontsOpen) CompactFontPicker(config, onChange)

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

    }
}

@Composable
fun ReadingSettingsEntry(config: JSONObject, onClick: () -> Unit) {
    val touch = LocalUiSize.current.touch
    val animationName = turnAnimationName(config.optInt("turnAnim", 0))
    val pageMode = if (config.getBoolean("scroll")) "连续滚动" else "分页"
    val hand = config.optString("hand", if (config.optBoolean("oneHand", false)) "right" else "off")
    val gesture = when (hand) {
        "left" -> "左手单手"
        "right" -> "右手单手"
        else -> "默认触区"
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = touch)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Outlined.Tune, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text("阅读设置", fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(
                "$pageMode · $animationName · $gesture", fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        SettingChevron()
    }
}

@Composable
private fun QuickStepperRow(
    label: String,
    value: String,
    touch: androidx.compose.ui.unit.Dp,
    canDecrease: Boolean,
    canIncrease: Boolean,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    describeValue: String
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = touch),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, Modifier.widthIn(min = 42.dp), fontSize = 15.sp, fontWeight = FontWeight.Medium)
        IconButton(onClick = onDecrease, enabled = canDecrease, modifier = Modifier.size(touch)) {
            Icon(Icons.Outlined.Remove, "减小$label", Modifier.size(22.dp))
        }
        Text(
            value, Modifier.widthIn(min = 48.dp).semantics { contentDescription = describeValue },
            textAlign = TextAlign.Center, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold
        )
        IconButton(onClick = onIncrease, enabled = canIncrease, modifier = Modifier.size(touch)) {
            Icon(Icons.Outlined.Add, "增大$label", Modifier.size(22.dp))
        }
    }
}
