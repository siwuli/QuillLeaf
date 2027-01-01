package cn.siwu.reader

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import kotlin.math.roundToInt

val THEME_ORDER = listOf(0, 1, 3, 2, 4)
fun themeName(index: Int): String = when (index) {
    0 -> "浅色"
    1 -> "暖色"
    2 -> "深色"
    3 -> "护眼"
    4 -> "纯黑"
    else -> "浅色"
}
fun weightName(index: Int): String = listOf("常规", "中等", "半粗", "加粗").getOrElse(index) { "常规" }
fun orientationName(index: Int): String = listOf("跟随系统", "竖屏", "横屏").getOrElse(index) { "跟随系统" }
fun handName(value: String): String = when (value) {
    "left" -> "左手"
    "right" -> "右手"
    else -> "关闭"
}
val TURN_ANIMATION_NAMES = listOf("无动画", "覆盖", "滑动")
fun turnAnimationName(index: Int): String = TURN_ANIMATION_NAMES.getOrElse(index) { "无动画" }

private fun pendingDownloads(db: Store) = db.keys("download:").size
private fun offlineSummary(db: Store): String {
    val offline = db.catalog().filter { it.epub && db.file(it).isFile }
    return "${offline.size} 本 · ${formatBytes(offline.sumOf { db.file(it).length() })}"
}

@Composable
fun TypographyControls(
    config: JSONObject,
    fontStore: FontStore,
    onChange: (JSONObject) -> Unit,
    showFontManagement: Boolean = false,
    onOpenFonts: (() -> Unit)? = null
) {
    val size = config.getInt("size")
    val height = config.getInt("height")
    val space = config.getInt("space")
    val edge = config.getInt("edge")
    val weight = config.getInt("weight")
    val vertical = config.getBoolean("vertical")
    var fontsOpen by rememberSaveable { mutableStateOf(false) }
    var advancedOpen by rememberSaveable { mutableStateOf(false) }

    fun change(key: String, value: Any) =
        onChange(settings(JSONObject(config.toString()).put(key, value)))
    fun changeWeight(index: Int) {
        val safe = index.coerceIn(0, 3)
        onChange(settings(JSONObject(config.toString()).put("weight", safe).put("bold", safe >= 3)))
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsCard {
            SliderSettingRow("字号", "$size", size.toFloat(), 13f..42f) {
                change("size", it.roundToInt().coerceIn(13, 42))
            }
            SettingDivider()
            SliderSettingRow("行距", if (height <= 10) "原书" else "%.1f".format(height / 10.0), height.toFloat(), 10f..30f) {
                change("height", it.roundToInt().coerceIn(10, 30))
            }
            SettingDivider()
            SliderSettingRow("左右边距", "$edge", edge.toFloat(), 8f..48f) {
                change("edge", it.roundToInt().coerceIn(8, 48))
            }
            SettingDivider()
            SettingRow(
                "字体", fontLabel(config, fontStore),
                onClick = { fontsOpen = !fontsOpen },
                trailing = {
                    Icon(
                        if (fontsOpen) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        null, Modifier.padding(start = 4.dp).size(22.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            )
        }
        if (fontsOpen) CompactFontPicker(config, onChange)
        SettingsCard {
            SettingRow(
                "字重与高级", "上下边距、字重、段距、竖排",
                onClick = { advancedOpen = !advancedOpen },
                trailing = {
                    Icon(
                        if (advancedOpen) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        null, Modifier.padding(start = 4.dp).size(22.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            )
            if (advancedOpen) {
                for ((key, label) in listOf("topMargin" to "上边距", "bottomMargin" to "下边距")) {
                    SettingDivider()
                    val margin = config.optInt(key, 8)
                    SliderSettingRow(label, margin.toString(), margin.toFloat(), 0f..36f) {
                        change(key, it.roundToInt().coerceIn(0, 36))
                    }
                }
                SettingDivider()
                ChoiceSettingRow("字重", listOf("常规", "中等", "半粗", "加粗"), weight) { changeWeight(it) }
                SettingDivider()
                SliderSettingRow("段距", if (space == 0) "原书" else "%.1f".format(space / 10.0), space.toFloat(), 0f..24f) {
                    change("space", it.roundToInt().coerceIn(0, 24))
                }
                SettingDivider()
                SwitchRow("竖排", vertical) { change("vertical", it) }
            }
        }
        if (showFontManagement && onOpenFonts != null) {
            SettingsCard {
                SettingRow("字体管理", "导入、下载或删除本机字体", onClick = onOpenFonts)
            }
        }
    }
}

/**
 * The complete reading settings tree. It is reused by the reader quick panel and the library,
 * owns its own sub-page back stack, and persists every change through onChange immediately.
 */
@Composable
fun ReadingSettingsFlow(
    db: Store,
    config: JSONObject,
    onChange: (JSONObject) -> Unit,
    onBack: () -> Unit,
    startRoute: String = "root",
    onLogout: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val fontStore = remember { FontStore(context) }
    val tick by db.changes.collectAsState()
    val screen = LocalScreen.current
    val ink = screen.ink
    val eink = screen.eink
    val keySettings = LocalKeySettings.current
    var route by rememberSaveable { mutableStateOf(startRoute) }
    var stack by remember { mutableStateOf(listOf<String>()) }
    var confirmReset by remember { mutableStateOf(false) }

    fun go(next: String) {
        stack = stack + route
        route = next
    }
    fun goBack() {
        if (stack.isNotEmpty()) {
            route = stack.last()
            stack = stack.dropLast(1)
        } else onBack()
    }
    fun change(key: String, value: Any) =
        onChange(settings(JSONObject(config.toString()).put(key, value)))
    fun changeHand(value: String) =
        onChange(settings(JSONObject(config.toString()).put("hand", value).put("oneHand", value != "off")))

    BackHandler(onBack = ::goBack)

    val tone = config.getInt("tone")
    val light = config.getInt("light")
    val size = config.getInt("size")
    val weight = config.getInt("weight")
    val scroll = config.getBoolean("scroll")
    val topBar = config.optBoolean("topBar", true)
    val footer = config.getBoolean("footer")
    val pageInfo = config.getBoolean("pageInfo")
    val clock = config.optBoolean("clock", true)
    val battery = config.optBoolean("battery", true)
    val zone = config.getInt("zone")
    val reverse = config.getBoolean("reverse")
    val oneHand = config.getBoolean("oneHand")
    val hand = config.optString("hand", if (oneHand) "right" else "off")
    val keys = config.getBoolean("keys")
    val volumeOn = keySettings.volumeEnabled(screen.recognizedEreader, keys)
    val statusBar = config.getBoolean("statusBar")
    val navBar = config.getBoolean("navBar")
    val orientation = config.getInt("orientation")
    val keepAwake = config.getBoolean("keepAwake")
    val turnAnim = config.optInt("turnAnim", 0).coerceIn(0, 2)
    val animationName = turnAnimationName(turnAnim)

    when (route) {
        "root" -> SettingsScaffold("阅读设置", ::goBack) {
            SettingsCard {
                GroupEntry("排版与字体", "字号 $size · ${fontLabel(config, fontStore)}", Icons.Outlined.TextFields) { go("group:typography") }
                SettingDivider()
                GroupEntry(
                    "翻页与手势",
                    "${if (scroll) "连续滚动" else "分页"} · $animationName · " +
                        if (hand == "off") "触区 $zone%" else "${handName(hand)}单手",
                    Icons.Outlined.TouchApp
                ) { go("group:page") }
                SettingDivider()
                GroupEntry(
                    "阅读显示",
                    "${themeName(tone)} · ${if (light < 0) "亮度自动" else "亮度 $light%"}",
                    Icons.Outlined.Palette
                ) { go("group:display") }
                SettingDivider()
                GroupEntry(
                    "水墨屏",
                    "${screen.profile.label} · ${screen.mode.label} · ${screen.pageMode.label}",
                    Icons.Outlined.Devices
                ) { go("group:eink") }
                SettingDivider()
                GroupEntry(
                    "实体按键",
                    "按键翻页${if (keySettings.enabled) "开" else "关"}${if (volumeOn) " · 音量键" else ""}",
                    Icons.Outlined.Keyboard
                ) { go("group:keys") }
            }
            SettingsCard {
                SettingRow("恢复默认阅读设置", onClick = { confirmReset = true }, error = true)
            }
        }

        "group:typography" -> SettingsScaffold("排版与字体", ::goBack) {
            TypographyControls(
                config, fontStore, onChange,
                showFontManagement = true,
                onOpenFonts = { go("fonts") }
            )
        }

        "fonts" -> SettingsScaffold("字体管理", ::goBack) {
            FontsPage(config, onChange)
        }

        "group:page" -> SettingsScaffold("翻页与手势", ::goBack) {
            SettingsCard {
                ChoiceSettingRow(
                    "阅读方式", listOf("分页", "连续滚动"),
                    if (scroll) 1 else 0
                ) { if (it == 1) change("scroll", true) else change("scroll", false) }
                if (!scroll) {
                    SettingDivider()
                    if (!eink) {
                        ChoiceSettingRow(
                            "分页渲染", listOf("静态", "标准"),
                            if (screen.fastPages) 0 else 1
                        ) { screen.choosePages(if (it == 0) PageMode.STATIC else PageMode.NORMAL) }
                        SettingDivider()
                    }
                    val forced = if (eink) "（水墨屏即时）" else if (screen.fastPages) "（静态即时）" else ""
                    ChoiceSettingRow(
                        "翻页动画$forced", TURN_ANIMATION_NAMES, turnAnim
                    ) { change("turnAnim", it) }
                }
                SettingDivider()
                SliderSettingRow(
                    "点击区域", "$zone%", zone.toFloat(), 15f..40f
                ) { change("zone", it.roundToInt().coerceIn(15, 40)) }
                if (hand == "off") {
                    SettingDivider()
                    SwitchRow("交换左右点击", reverse) { change("reverse", it) }
                }
                SettingDivider()
                ChoiceSettingRow(
                    "单手翻页", listOf("关闭", "右手", "左手"),
                    listOf("off", "right", "left").indexOf(hand).coerceAtLeast(0)
                ) {
                    changeHand(listOf("off", "right", "left")[it])
                }
            }
            TouchZonePreview(hand, zone, reverse)
        }

        "group:display" -> SettingsScaffold("阅读显示", ::goBack) {
            SettingsCard {
                ChoiceSettingRow("主题", listOf("浅色", "暖色", "护眼", "深色", "纯黑"), THEME_ORDER.indexOf(tone)) {
                    change("tone", THEME_ORDER[it])
                }
                SettingDivider()
                SwitchRow("亮度跟随系统", light < 0) { follow ->
                    change("light", if (follow) -1 else 50)
                }
                SettingDivider()
                SliderSettingRow(
                    "亮度", if (light < 0) "跟随系统" else "$light%",
                    (if (light < 0) 50 else light).toFloat(), 2f..100f, enabled = light >= 0
                ) {
                    change("light", it.roundToInt().coerceIn(2, 100))
                }
            }
            SettingsCard {
                SwitchRow("顶部章节", topBar) { change("topBar", it) }
                SettingDivider()
                SwitchRow("底部信息栏", footer) { change("footer", it) }
                SettingDivider()
                SwitchRow("页码与进度", pageInfo) { change("pageInfo", it) }
                SettingDivider()
                SwitchRow("时钟", clock) { change("clock", it) }
                SettingDivider()
                SwitchRow("电量", battery) { change("battery", it) }
            }
            SettingsCard {
                SwitchRow("系统状态栏", statusBar) { change("statusBar", it) }
                SettingDivider()
                SwitchRow("导航栏", navBar) { change("navBar", it) }
                SettingDivider()
                ChoiceSettingRow("屏幕方向", listOf("跟随系统", "竖屏", "横屏"), orientation) { change("orientation", it) }
                SettingDivider()
                SwitchRow("阅读时常亮", keepAwake) { change("keepAwake", it) }
            }
        }

        "group:eink" -> SettingsScaffold("水墨屏", ::goBack) {
            DeviceControls()
        }

        "group:keys" -> SettingsScaffold("实体按键", ::goBack) {
            SettingsCard {
                SwitchRow("音量键翻页", volumeOn) {
                    keySettings.setVolume(it)
                    change("keys", it)
                }
            }
            KeyControls()
        }

        "diagnostics" -> SettingsScaffold("设备诊断", ::goBack) {
            DeviceDiagnostics()
        }

        "dav" -> SettingsScaffold("WebDAV 与备份", ::goBack) {
            DavPanel(db, tick)
        }

        "downloads" -> SettingsScaffold("下载与离线", ::goBack) {
            DownloadsPanel(db)
        }

        "account" -> SettingsScaffold("Grimmory 账号", ::goBack) {
            AccountPanel(db, onLogout)
        }
    }

    if (confirmReset) ConfirmDialog(
        title = "恢复默认阅读设置？",
        text = "字号、主题、翻页和操作设置将回到初始值；不会修改书籍、阅读进度、界面大小或本机字体文件。",
        confirmLabel = "恢复默认",
        onDismiss = { confirmReset = false },
        onConfirm = {
            onChange(settings(JSONObject()))
            stack = emptyList()
            route = "root"
            confirmReset = false
        }
    )
}

@Composable
private fun GroupEntry(label: String, summary: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 58.dp).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primary.copy(alpha = .12f), tonalElevation = 0.dp) {
            Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(21.dp), tint = MaterialTheme.colorScheme.primary)
            }
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(label, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(summary, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        SettingChevron()
    }
}

@Composable
private fun TouchZonePreview(hand: String, zone: Int, reverse: Boolean) {
    val oneHand = hand != "off"
    val leftLabel = if (oneHand) "下一页" else if (reverse) "下一页" else "上一页"
    val rightLabel = if (oneHand) "下一页" else if (reverse) "上一页" else "下一页"
    val centerWeight = (100 - zone * 2).coerceAtLeast(20).toFloat()
    val shape = RoundedCornerShape(12.dp)
    val border = if (LocalScreen.current.ink) Color.Black else MaterialTheme.colorScheme.outlineVariant
    val description = buildString {
        append("触区示意：左侧$leftLabel，中部菜单，右侧$rightLabel")
        if (oneHand) append("，${handName(hand)}下方角落上一页")
    }
    Box(
        Modifier.fillMaxWidth().height(112.dp).clip(shape).border(1.dp, border, shape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .semantics { contentDescription = description }
    ) {
        Row(Modifier.fillMaxSize()) {
            ZoneBlock(
                leftLabel, Modifier.weight(zone.toFloat()).fillMaxHeight(),
                MaterialTheme.colorScheme.primary.copy(alpha = .12f)
            )
            ZoneBlock(
                "菜单", Modifier.weight(centerWeight).fillMaxHeight(),
                MaterialTheme.colorScheme.surfaceContainerHigh
            )
            ZoneBlock(
                rightLabel, Modifier.weight(zone.toFloat()).fillMaxHeight(),
                MaterialTheme.colorScheme.primary.copy(alpha = .12f)
            )
        }
        if (oneHand) Box(
            Modifier.align(if (hand == "left") Alignment.BottomStart else Alignment.BottomEnd)
                .padding(4.dp)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = .2f), RoundedCornerShape(8.dp))
                .padding(horizontal = 8.dp, vertical = 10.dp)
        ) {
            Text("上一页", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun ZoneBlock(label: String, modifier: Modifier, color: Color) {
    Box(modifier.background(color), contentAlignment = Alignment.Center) {
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun AccountPanel(db: Store, onLogout: (() -> Unit)?) {
    var confirm by remember { mutableStateOf(false) }
    val account = if (db.standalone) "本地书库"
        else db.vault.get(db.id)?.str("user").orEmpty().ifBlank { "服务器账号" }
    SettingsCard {
        InfoRow("当前书库", account)
        if (onLogout != null) {
            SettingDivider()
            SettingRow(
                if (db.standalone) "切换到服务器" else "退出账号",
                onClick = { if (db.standalone) onLogout() else confirm = true },
                error = !db.standalone
            )
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("退出账号？") },
        text = { Text("已下载的书仅原账号可见。") },
        confirmButton = {
            TextButton(onClick = {
                confirm = false
                onLogout?.invoke()
            }) { Text("退出账号", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton({ confirm = false }) { Text("取消") } }
    )
}

@Composable
fun DownloadsPanel(db: Store) {
    val tick by db.changes.collectAsState()
    val books = remember(tick) { db.catalog() }
    val tasks = remember(tick) {
        db.keys("download:").mapNotNull { key ->
            books.firstOrNull { it.key == key }?.let { book -> Triple(book, db.get("download:$key"), db.get("queue:$key").isNotBlank()) }
        }
    }
    val offline = remember(tick) { books.filter { it.epub && db.file(it).isFile } }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsSectionLabel("进行中的任务")
        SettingsCard {
            if (tasks.isEmpty()) InfoRow("下载任务", "暂无")
            else tasks.forEachIndexed { index, (book, state, queued) ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(book.title, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(state.ifBlank { "等待下载" }, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = {
                        if (queued) db.pause(book) else db.request(listOf(book))
                    }) { Text(if (queued) "暂停" else "继续") }
                }
                if (index < tasks.lastIndex) SettingDivider()
            }
        }
        SettingsSectionLabel("已下载")
        SettingsCard {
            InfoRow("离线书籍", "${offline.size} 本")
            SettingDivider()
            InfoRow("占用空间", formatBytes(offline.sumOf { db.file(it).length() }))
        }
        Text("下载在「离线」页与书库中同步显示，暂停的任务可随时继续。", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
