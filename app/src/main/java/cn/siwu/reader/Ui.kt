package cn.siwu.reader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** UI density is a device preference; it is deliberately not part of the synced reading config. */
enum class UiSize(val label: String, val scale: Float) {
    COMPACT("紧凑", 0.86f),
    STANDARD("标准", 0.92f),
    LARGE("大", 1.05f);

    /** A real 48dp touch target in the original system density, independent of UI density. */
    val touch: androidx.compose.ui.unit.Dp get() = 48.dp / scale
}

val LocalUiSize = staticCompositionLocalOf { UiSize.STANDARD }

@Composable
fun SettingsScaffold(
    title: String,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    val touch = LocalUiSize.current.touch
    Box(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(Modifier.fillMaxHeight().widthIn(max = 560.dp).fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = touch).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(touch)) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回", Modifier.size(22.dp))
                }
                Text(
                    title, Modifier.weight(1f).padding(horizontal = 4.dp),
                    fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                actions()
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                    .navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content
            )
            Spacer(Modifier.navigationBarsPadding().height(12.dp))
        }
    }
}

@Composable
fun SettingsCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val ink = LocalScreen.current.ink
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = if (ink) Color.White else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (ink) BorderStroke(1.dp, Color.Black) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .45f)),
        tonalElevation = 0.dp,
        content = { Column(content = content) }
    )
}

@Composable
fun SettingsSectionLabel(text: String) {
    Text(
        text, Modifier.padding(start = 4.dp, top = 2.dp),
        fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary
    )
}

@Composable
fun SettingDivider() {
    HorizontalDivider(
        Modifier.padding(start = 14.dp, end = 10.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .55f)
    )
}

@Composable
fun SettingChevron(visible: Boolean = true) {
    if (visible) Icon(
        Icons.Outlined.ChevronRight, null, Modifier.padding(start = 4.dp).size(22.dp),
        tint = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
fun SettingRow(
    label: String,
    value: String = "",
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    error: Boolean = false,
    trailing: @Composable () -> Unit = { SettingChevron(onClick != null) }
) {
    val touch = LocalUiSize.current.touch
    Row(
        Modifier.fillMaxWidth().heightIn(min = touch)
            .then(if (onClick != null) Modifier.clickable(enabled = enabled, onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label, Modifier.weight(1f), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = when {
                !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .55f)
                error -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.onSurface
            }
        )
        if (value.isNotBlank()) Text(
            value, Modifier.padding(start = 8.dp), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (enabled) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .55f)
        )
        trailing()
    }
}

@Composable
fun InfoRow(label: String, value: String) {
    SettingRow(label, value, trailing = {})
}

@Composable
fun SwitchRow(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val touch = LocalUiSize.current.touch
    Row(
        Modifier.fillMaxWidth().heightIn(min = touch)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 14.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label, Modifier.weight(1f), fontSize = 15.sp,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .55f)
        )
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
fun ChoiceSettingRow(
    label: String,
    options: List<String>,
    selected: Int,
    enabled: Boolean = true,
    onChoose: (Int) -> Unit
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val touch = LocalUiSize.current.touch
    SettingRow(
        label, options.getOrElse(selected) { "" }, onClick = if (enabled) ({ open = true }) else null, enabled = enabled
    )
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(label) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                options.forEachIndexed { index, option ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = touch).clickable {
                            open = false
                            onChoose(index)
                        }.padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = selected == index, onClick = null)
                        Text(option, Modifier.padding(start = 10.dp), fontSize = 15.sp)
                    }
                }
            }
        },
        confirmButton = { TextButton({ open = false }) { Text("取消") } }
    )
}

@Composable
fun SliderSettingRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    enabled: Boolean = true,
    onChange: (Float) -> Unit
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val touch = LocalUiSize.current.touch
    Column(Modifier.fillMaxWidth()) {
        SettingRow(
            label, valueText, enabled = enabled, onClick = if (enabled) ({ open = !open }) else null,
            trailing = {
                if (enabled) Icon(
                    if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    null, Modifier.padding(start = 4.dp).size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        )
        if (open && enabled) Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier.fillMaxWidth().heightIn(min = touch).padding(horizontal = 14.dp)
                .semantics { contentDescription = label }
        )
    }
}

@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text, fontSize = 15.sp) },
        confirmButton = { TextButton(onClick = { onDismiss(); onConfirm() }) { Text(confirmLabel, color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
fun CompactAction(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    container: Color = MaterialTheme.colorScheme.surfaceContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSurface
) {
    val touch = LocalUiSize.current.touch
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier.heightIn(min = touch).background(if (enabled) container else container.copy(alpha = .45f), shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(22.dp), tint = contentColor.copy(alpha = if (enabled) 1f else .5f))
        Text(
            label, Modifier.padding(start = if (icon != null) 6.dp else 0.dp), fontSize = 13.sp,
            color = contentColor.copy(alpha = if (enabled) 1f else .5f), fontWeight = FontWeight.Medium, maxLines = 1
        )
    }
}
