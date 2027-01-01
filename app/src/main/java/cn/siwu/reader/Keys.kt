package cn.siwu.reader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.view.KeyEvent
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

/** A physical key identity: scanCode survives vendor keyCode remapping. */
data class KeyStroke(val keyCode: Int, val scanCode: Int, val vendorId: Int, val productId: Int)

enum class NavAction { PREV, NEXT }
data class KeyDecision(val handled: Boolean, val forward: Boolean? = null)
data class PhysicalPress(val deviceId: Int, val keyCode: Int, val scanCode: Int)

/** Tracks a physical DOWN until its matching UP/cancel; ignores duplicate DOWNs. */
class KeyPressTracker {
    private val down = mutableSetOf<PhysicalPress>()
    fun isDown(press: PhysicalPress) = press in down
    fun markDown(press: PhysicalPress) = down.add(press)
    fun release(press: PhysicalPress) = down.remove(press)
    fun clear() = down.clear()
}

/** Keys whose system/media/editing meaning must never be claimed by page turning. */
private val RESERVED_KEYS = setOf(
    KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_BACK,
    KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_SEARCH, 219 /* KEYCODE_ASSIST */, KeyEvent.KEYCODE_VOICE_ASSIST,
    KeyEvent.KEYCODE_CAMERA, KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_HEADSETHOOK,
    KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_ESCAPE,
    KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_FORWARD_DEL, KeyEvent.KEYCODE_DPAD_CENTER,
    KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.KEYCODE_MOVE_END, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN,
    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP, KeyEvent.KEYCODE_MEDIA_NEXT,
    KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
    KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_CLOSE,
    KeyEvent.KEYCODE_MEDIA_EJECT, KeyEvent.KEYCODE_MEDIA_RECORD,
    KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT, KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT,
    KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT, KeyEvent.KEYCODE_META_LEFT, KeyEvent.KEYCODE_META_RIGHT,
    KeyEvent.KEYCODE_FUNCTION, KeyEvent.KEYCODE_SYM,
)

private val PRINTABLE_KEYS = setOf(
    KeyEvent.KEYCODE_COMMA, KeyEvent.KEYCODE_PERIOD, KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_EQUALS,
    KeyEvent.KEYCODE_LEFT_BRACKET, KeyEvent.KEYCODE_RIGHT_BRACKET, KeyEvent.KEYCODE_BACKSLASH,
    KeyEvent.KEYCODE_SEMICOLON, KeyEvent.KEYCODE_APOSTROPHE, KeyEvent.KEYCODE_GRAVE,
    KeyEvent.KEYCODE_SLASH, KeyEvent.KEYCODE_AT, KeyEvent.KEYCODE_STAR, KeyEvent.KEYCODE_PLUS,
    KeyEvent.KEYCODE_POUND,
)

/**
 * Learning is intentionally limited to navigation-like/vendor keys. Typing keys,
 * media controls, Back/Home/Power/AI and volume keep their system meaning.
 */
fun isLearnableKey(keyCode: Int, scanCode: Int): Boolean {
    if (keyCode == KeyEvent.KEYCODE_UNKNOWN) return scanCode != 0
    if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) return false
    if (keyCode in RESERVED_KEYS) return false
    if (keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) return false
    if (keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) return false
    if (keyCode in PRINTABLE_KEYS) return false
    return true
}

/**
 * Pure routing table. Standard PAGE_UP/DOWN and (in paginated reading) DPAD
 * left/right always route to page turns when the reader session is active;
 * volume keys only when the user's effective volume toggle is on. Learned keys
 * are matched by scanCode+keyCode+vendor+product before the standard table.
 */
fun routeKey(
    stroke: KeyStroke,
    allowDpad: Boolean,
    volumeEnabled: Boolean,
    enabled: Boolean,
    invert: Boolean,
    learned: Map<KeyStroke, NavAction>,
): KeyDecision {
    val code = stroke.keyCode
    var action: NavAction? = when {
        !enabled -> null
        code == KeyEvent.KEYCODE_VOLUME_UP -> if (volumeEnabled) NavAction.PREV else null
        code == KeyEvent.KEYCODE_VOLUME_DOWN -> if (volumeEnabled) NavAction.NEXT else null
        else -> learned[stroke] ?: when (code) {
            KeyEvent.KEYCODE_PAGE_UP -> NavAction.PREV
            KeyEvent.KEYCODE_PAGE_DOWN -> NavAction.NEXT
            KeyEvent.KEYCODE_DPAD_LEFT -> if (allowDpad) NavAction.PREV else null
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (allowDpad) NavAction.NEXT else null
            else -> null
        }
    }
    if (action == null) return KeyDecision(false)
    if (invert) action = if (action == NavAction.PREV) NavAction.NEXT else NavAction.PREV
    return KeyDecision(true, action == NavAction.NEXT)
}

fun volumeFlipEffective(override: Int, recognizedEreader: Boolean, legacyKeys: Boolean): Boolean = when (override) {
    1 -> true
    0 -> false
    else -> recognizedEreader || legacyKeys
}

class ReaderKeySession(
    val onTurn: (Boolean, Long, Long) -> Unit,
    val allowDpad: Boolean,
    val volumeEnabled: Boolean,
)

/**
 * Device-local input preferences. Learned keys are stored per Build identity and
 * physical input device (vendor/product + scanCode + keyCode), never synced.
 */
class KeySettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("input", Context.MODE_PRIVATE)
    private val deviceKey = listOf(Build.MANUFACTURER, Build.MODEL, Build.DEVICE, Build.PRODUCT)
        .joinToString("|") { it.trim().lowercase() }

    var volumeOverride by mutableIntStateOf(prefs.getInt("volumeOverride", -1))
        private set
    var invert by mutableStateOf(prefs.getBoolean("invert", false))
        private set
    var enabled by mutableStateOf(prefs.getBoolean("enabled", true))
        private set
    /** 0 = upper/previous slot, 1 = lower/next slot, 2 = diagnostics-only capture. */
    var captureSlot by mutableStateOf<Int?>(null)
        private set
    var lastCaptured by mutableStateOf<KeyStroke?>(null)
        private set
    var lastCaptureAccepted by mutableStateOf<Boolean?>(null)
        private set

    private fun root(): JSONObject = runCatching { JSONObject(prefs.getString("bindings", "{}") ?: "{}") }
        .getOrDefault(JSONObject())
    private fun deviceObject(): JSONObject = root().optJSONObject(deviceKey) ?: JSONObject()
    private var cachedBindings: Map<KeyStroke, NavAction>? = null
    private fun saveDevice(obj: JSONObject) {
        cachedBindings = null
        val all = root().put(deviceKey, obj)
        prefs.edit().putString("bindings", all.toString()).apply()
    }
    private fun strokeJson(s: KeyStroke) = JSONObject()
        .put("keyCode", s.keyCode).put("scanCode", s.scanCode)
        .put("vendorId", s.vendorId).put("productId", s.productId)
    private fun strokeFromJson(o: JSONObject?): KeyStroke? = o?.let {
        KeyStroke(it.optInt("keyCode"), it.optInt("scanCode"), it.optInt("vendorId"), it.optInt("productId"))
    }

    fun binding(slot: Int): KeyStroke? = strokeFromJson(deviceObject().optJSONObject(if (slot == 0) "up" else "down"))
    fun learned(): Map<KeyStroke, NavAction> {
        cachedBindings?.let { return it }
        val obj = deviceObject()
        val out = linkedMapOf<KeyStroke, NavAction>()
        strokeFromJson(obj.optJSONObject("up"))?.let { out[it] = NavAction.PREV }
        strokeFromJson(obj.optJSONObject("down"))?.let { out[it] = NavAction.NEXT }
        cachedBindings = out
        return out
    }
    fun bindingLabel(slot: Int): String = binding(slot)?.let {
        "key ${it.keyCode} · scan ${it.scanCode}"
    } ?: "默认"
    fun volumeEnabled(recognizedEreader: Boolean, legacyKeys: Boolean): Boolean =
        volumeFlipEffective(volumeOverride, recognizedEreader, legacyKeys)
    fun setVolume(value: Boolean) {
        volumeOverride = if (value) 1 else 0
        prefs.edit().putInt("volumeOverride", volumeOverride).apply()
    }
    fun changeInvert(value: Boolean) {
        invert = value
        prefs.edit().putBoolean("invert", value).apply()
    }
    fun changeEnabled(value: Boolean) {
        enabled = value
        prefs.edit().putBoolean("enabled", value).apply()
    }
    fun startCapture(slot: Int) {
        captureSlot = slot
        lastCaptured = null
        lastCaptureAccepted = null
    }
    fun stopCapture() { captureSlot = null }
    fun clearLearned() {
        cachedBindings = null
        val all = root()
        all.remove(deviceKey)
        prefs.edit().putString("bindings", all.toString()).apply()
        captureSlot = null
        lastCaptured = null
        lastCaptureAccepted = null
    }
    fun capture(stroke: KeyStroke): Boolean {
        val slot = captureSlot ?: return false
        val learnable = isLearnableKey(stroke.keyCode, stroke.scanCode)
        lastCaptured = stroke
        lastCaptureAccepted = learnable
        captureSlot = null
        if (!learnable || slot == 2) return learnable
        val obj = deviceObject()
        val target = if (slot == 0) "up" else "down"
        val other = if (slot == 0) "down" else "up"
        if (strokeFromJson(obj.optJSONObject(other)) == stroke) obj.remove(other)
        obj.put(target, strokeJson(stroke))
        saveDevice(obj)
        return true
    }
}

val LocalKeySettings = staticCompositionLocalOf<KeySettings> { error("Missing key settings") }

private fun strokeText(s: KeyStroke) = "keyCode=${s.keyCode}, scanCode=${s.scanCode}, vendorId=${s.vendorId}, productId=${s.productId}"

@Composable
fun KeyControls() {
    val keys = LocalKeySettings.current
    DisposableEffect(Unit) { onDispose { keys.stopCapture() } }
    SettingsCard {
        SwitchRow("实体键翻页", keys.enabled) { keys.changeEnabled(it) }
        SettingDivider()
        SwitchRow("反转按键方向", keys.invert) { keys.changeInvert(it) }
        SettingDivider()
        SettingRow("上键（上一页）", keys.bindingLabel(0), onClick = { keys.startCapture(0) })
        SettingDivider()
        SettingRow("下键（下一页）", keys.bindingLabel(1), onClick = { keys.startCapture(1) })
        if (keys.captureSlot != null) {
            SettingDivider()
            InfoRow("正在学习", if (keys.captureSlot == 0) "请按上一页实体键" else "请按下一页实体键")
        }
        keys.lastCaptured?.let {
            SettingDivider()
            InfoRow("最近按键", (if (keys.lastCaptureAccepted == true) "已接受" else "未绑定") + " · " + strokeText(it))
        }
        SettingDivider()
        SettingRow("清除学习键（恢复默认）", onClick = { keys.clearLearned() })
    }
}

@Composable
fun DeviceDiagnostics() {
    val policy = LocalScreen.current
    val keys = LocalKeySettings.current
    val context = LocalContext.current
    DisposableEffect(Unit) { onDispose { keys.stopCapture() } }
    val buildText = listOf(
        "MANUFACTURER" to Build.MANUFACTURER,
        "BRAND" to Build.BRAND,
        "MODEL" to Build.MODEL,
        "DEVICE" to Build.DEVICE,
        "PRODUCT" to Build.PRODUCT,
    )
    fun report(): String = buildString {
        appendLine("QuillLeaf device diagnostics")
        for ((name, value) in buildText) appendLine("$name=$value")
        appendLine("Android=${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        appendLine("profile=${policy.profile.id} (${policy.profile.label})")
        appendLine("eink=${policy.effectiveEink} mode=${policy.mode}")
        appendLine("monochrome=${policy.monochrome}")
        appendLine("refresh=${policy.refreshStatus()}")
        keys.binding(0)?.let { appendLine("learnedUpper=${strokeText(it)}") }
        keys.binding(1)?.let { appendLine("learnedLower=${strokeText(it)}") }
        keys.lastCaptured?.let { appendLine("lastRaw=${strokeText(it)} accepted=${keys.lastCaptureAccepted}") }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsCard {
            SwitchRow("本次翻页计时", policy.traceEnabled) { policy.trace(it) }
            if (policy.traceEnabled) {
                SettingDivider()
                Text("翻页与输入各留最近 12 条，关闭即清空。无法测量实体屏显色时间；输入时间来自事件时间戳。", Modifier.padding(horizontal = 14.dp, vertical = 8.dp), fontSize = 13.sp)
                val report = policy.timings.report()
                if (report.lines().size > 4) {
                    Text(report, Modifier.padding(horizontal = 14.dp), fontSize = 12.sp, lineHeight = 17.sp)
                    TextButton(onClick = {
                        context.getSystemService(ClipboardManager::class.java)
                            ?.setPrimaryClip(ClipData.newPlainText("QuillLeaf timings", report))
                        Toast.makeText(context, "翻页计时已复制", Toast.LENGTH_SHORT).show()
                    }) { Text("仅复制翻页计时") }
                }
            }
        }
        SettingsCard {
            buildText.forEachIndexed { index, (name, value) ->
                if (index > 0) SettingDivider()
                InfoRow(name, value)
            }
            SettingDivider()
            InfoRow("识别", policy.profile.label)
            SettingDivider()
            InfoRow("墨水屏优化", if (policy.effectiveEink) "开启" else "关闭")
            SettingDivider()
            InfoRow("单色显示", if (policy.monochrome) "开启" else "关闭（保留原色）")
            SettingDivider()
            InfoRow("硬件全刷", policy.refreshStatus())
        }
        SettingsCard {
            SettingRow("捕获一个原始按键", "只在本页捕获，不保存为映射", onClick = { keys.startCapture(2) })
            if (keys.captureSlot == 2) {
                SettingDivider()
                InfoRow("正在捕获", "请按任意实体键")
            }
            keys.lastCaptured?.let {
                SettingDivider()
                InfoRow("按键原始编码", strokeText(it))
            }
        }
        Button(onClick = {
            runCatching {
                context.getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText("QuillLeaf diagnostics", report()))
            }.onSuccess {
                Toast.makeText(context, "诊断信息已复制", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, "无法复制诊断信息", Toast.LENGTH_SHORT).show()
            }
        }, modifier = Modifier.fillMaxWidth()) { Text("复制诊断信息", fontSize = 14.sp) }
    }
}
