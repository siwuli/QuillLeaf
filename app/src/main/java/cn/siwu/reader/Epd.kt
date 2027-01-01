package cn.siwu.reader

import android.content.Context
import android.os.Build
import android.view.View
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import java.lang.reflect.Modifier as ReflectModifier

enum class InkMode(val label: String) { AUTO("自动"), ON("手动"), OFF("关闭") }
enum class PageMode(val label: String) { AUTO("自动"), STATIC("静态"), NORMAL("标准") }

fun useStaticPages(mode: PageMode, profile: DeviceProfile) =
    mode == PageMode.STATIC || (mode == PageMode.AUTO && profile == IFLYTEK_R3_PROFILE)

enum class Capability { SYSTEM, BOOX, IFLYTEK_R3 }

/** Values are immutable facts; a failed runtime call downgrades availability, not identity. */
data class DeviceProfile(
    val id: String,
    val label: String,
    val eink: Boolean,
    val color: Boolean?,
    val adapter: Capability,
)

val UNKNOWN_PROFILE = DeviceProfile("unknown", "未识别", false, null, Capability.SYSTEM)
val BOOX_PROFILE = DeviceProfile("boox", "BOOX", true, null, Capability.BOOX)
val IFLYTEK_R3_PROFILE = DeviceProfile("iflytek_r3", "iFlytek R3 / 起点", true, true, Capability.IFLYTEK_R3)

fun interface EpdRefreshController { fun full(view: View): Boolean }

fun isBoox(maker: String, brand: String) =
    listOf(maker, brand).any { it.trim().lowercase() in setOf("onyx", "onyx international", "boox", "onyx boox") }

/**
 * Narrow Qidian/iFlytek R3 identity from the public KOReader device report
 * (koReader issue #8482 / android-luajit-launcher PR #576). Never match all
 * iFlytek devices, marketing model names, resolution, or brand substrings.
 */
fun isIflytekR3(maker: String, model: String, device: String, product: String) =
    maker.trim().equals("iflytek", ignoreCase = true) &&
        model.trim().equals("iflytek ebook r3", ignoreCase = true) &&
        device.trim().equals("xf-r3", ignoreCase = true) &&
        product.trim().equals("xf-r3", ignoreCase = true)

fun detectProfile(
    maker: String,
    brand: String,
    model: String,
    device: String = "",
    product: String = "",
): DeviceProfile = when {
    isIflytekR3(maker, model, device, product) -> IFLYTEK_R3_PROFILE
    isBoox(maker, brand) -> BOOX_PROFILE
    maker.equals("Boyue", true) && model.startsWith("T61", true) ->
        DeviceProfile("boyue_t61", "Boyue T61", true, null, Capability.SYSTEM)
    maker.equals("Hisense", true) && model.uppercase() in setOf("HISENSE A9", "HISENSE TOUCH", "HISENSE A5") ->
        DeviceProfile("hisense", "Hisense 墨水屏", true, null, Capability.SYSTEM)
    else -> UNKNOWN_PROFILE
}

fun detectedInk(maker: String, brand: String, model: String, device: String = "", product: String = ""): Boolean =
    detectProfile(maker, brand, model, device, product).eink

fun inkEnabled(mode: InkMode, detected: Boolean) = mode == InkMode.ON || (mode == InkMode.AUTO && detected)

/** A missing legacy preference means the new color-preserving default, not black-and-white. */
fun defaultMonochrome(stored: Boolean?): Boolean = stored ?: false

/**
 * Counts only completed page changes. Callers must emit one completion only when
 * the rendered page actually changed; repeated/blocked/cancelled turns never call it.
 */
class PageRefresh {
    var completed = 0
        private set

    fun reset() { completed = 0 }

    fun complete(
        page: String,
        enabled: Boolean,
        interval: Int,
        force: Boolean,
        full: () -> Boolean,
    ): Boolean = onCompleted(enabled, interval, force, full)

    fun onCompleted(enabled: Boolean, interval: Int, force: Boolean, full: () -> Boolean): Boolean {
        if (!enabled) { reset(); return false }
        val limit = if (interval < 0) 10 else interval
        if (limit == 0) { reset(); return false }
        completed++
        if (!force && completed < limit) return false
        val refreshed = runCatching(full).getOrDefault(false)
        if (refreshed) reset()
        return refreshed
    }
}

/** Existing BOOX SDK path, preserved verbatim in behavior. */
private fun booxAdapter(): EpdRefreshController? {
    if (!isBoox(Build.MANUFACTURER, Build.BRAND)) return null
    return runCatching {
        val pkg = "com.onyx.android.sdk.api.device.epd."
        val mode = Class.forName(pkg + "UpdateMode")
        val gc = mode.getField("GC").get(null)
        val method = Class.forName(pkg + "EpdController").getMethod("invalidate", View::class.java, mode)
        check(ReflectModifier.isStatic(method.modifiers))
        EpdRefreshController { view ->
            runCatching { method.invoke(null, view, gc) != false }.getOrDefault(false)
        }
    }.getOrNull()
}

/**
 * R3-only one-shot adapter. It uses only the public proxy class/method resolution
 * and the public eink system-service name; it never bypasses hidden-API policy,
 * never calls setAccessible, and never touches sysfs or unrelated classes.
 */
private fun r3Adapter(ctx: Context): EpdRefreshController? {
    val manager = runCatching { ctx.getSystemService("eink") }.getOrNull() ?: return null
    val cls = runCatching { Class.forName("android.os.EinkManager") }.getOrNull() ?: return null
    if (!cls.isInstance(manager)) return null
    val method = runCatching { cls.getMethod("sendOneFullFrame") }.getOrNull() ?: return null
    if (ReflectModifier.isStatic(method.modifiers)) return null
    return EpdRefreshController { view ->
        runCatching {
            val service = view.context.getSystemService("eink")
            if (service == null || !cls.isInstance(service)) return@runCatching false
            refreshCallSucceeded(method.invoke(service))
        }.getOrDefault(false)
    }
}

/** A Boolean false is a real failure, not a successful void-style call. */
internal fun refreshCallSucceeded(result: Any?): Boolean = result !is Boolean || result

private fun adapter(profile: DeviceProfile, ctx: Context): EpdRefreshController? = when (profile.adapter) {
    Capability.BOOX -> booxAdapter()
    Capability.IFLYTEK_R3 -> r3Adapter(ctx)
    Capability.SYSTEM -> null
}

class ScreenPolicy(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("display", Context.MODE_PRIVATE)
    val profile = detectProfile(
        Build.MANUFACTURER, Build.BRAND, Build.MODEL, Build.DEVICE, Build.PRODUCT,
    )
    private val hardware = adapter(profile, ctx)
    private val counter = PageRefresh()
    internal val timings = TurnTimings()
    var traceEnabled by mutableStateOf(false)
        private set
    fun trace(value: Boolean) {
        timings.clear()
        traceEnabled = value
    }

    var capability by mutableStateOf(
        when {
            hardware == null -> Capability.SYSTEM
            profile.adapter == Capability.BOOX -> Capability.BOOX
            profile.adapter == Capability.IFLYTEK_R3 -> Capability.IFLYTEK_R3
            else -> Capability.SYSTEM
        }
    )
        private set
    var hardwareAvailable by mutableStateOf(hardware != null)
        private set
    var mode by mutableStateOf(InkMode.entries.getOrElse(prefs.getInt("mode", 0)) { InkMode.AUTO })
        private set
    /** Independent color axis: false keeps user paper/colors/images/highlights untouched. */
    var monochrome by mutableStateOf(defaultMonochrome(prefs.getBoolean("monochrome", false)))
        private set
    var pageMode by mutableStateOf(PageMode.entries.getOrElse(prefs.getInt("pageMode", 0)) { PageMode.AUTO })
        private set
    val fastPages get() = useStaticPages(pageMode, profile)
    fun choosePages(value: PageMode) {
        pageMode = value
        prefs.edit().putInt("pageMode", value.ordinal).apply()
    }
    var interval by mutableIntStateOf(prefs.getInt("interval", 10))
        private set
    var chapter by mutableStateOf(prefs.getBoolean("chapter", false))
        private set
    var picture by mutableStateOf(prefs.getBoolean("picture", false))
        private set

    /** E-ink performance axis only (animation/update policy, never color). */
    val effectiveEink get() = inkEnabled(mode, profile.eink)
    val eink get() = effectiveEink
    /** Legacy UI name now explicitly means monochrome presentation. */
    val ink get() = monochrome
    val recognizedEreader get() = profile.eink
    val supported get() = effectiveEink && hardwareAvailable && capability != Capability.SYSTEM
    val intervalEffective get() = if (interval < 0) 10 else interval

    fun refreshStatus(): String = when {
        !hardwareAvailable -> if (profile.adapter == Capability.SYSTEM) "无可验证硬件接口（系统管理）" else "接口不可访问（系统管理）"
        !effectiveEink -> "墨水屏优化关闭"
        capability == Capability.BOOX -> "BOOX 硬件全刷可用"
        capability == Capability.IFLYTEK_R3 -> "RK3566 社区接口已检测（待真机验证）"
        else -> "系统管理刷新"
    }

    fun set(
        m: InkMode = mode,
        n: Int = interval,
        c: Boolean = chapter,
        p: Boolean = picture,
        mono: Boolean = monochrome,
    ) {
        mode = m; interval = n; chapter = c; picture = p; monochrome = mono
        prefs.edit().putInt("mode", m.ordinal).putInt("interval", n)
            .putBoolean("chapter", c).putBoolean("picture", p).putBoolean("monochrome", mono).apply()
        counter.reset()
    }

    fun full(view: View): Boolean {
        if (!supported || !view.isAttachedToWindow || !view.hasWindowFocus()) return false
        if (hardware?.full(view) != true) {
            // The only R3 attempt was the guarded one-shot call. Never loop or fake a flash.
            capability = Capability.SYSTEM
            hardwareAvailable = false
            counter.reset()
            return false
        }
        counter.reset()
        return true
    }

    internal fun completedTurn(view: View?, chapterChanged: Boolean, image: Boolean, sample: TurnSample? = null) {
        if (view == null || !supported) {
            sample?.refresh = if (!effectiveEink) "off" else "sys"
            return
        }
        sample?.refresh = "pending"
        val force = (chapterChanged && chapter) || (image && picture)
        // Run after the scheduled traversal, not from its animation phase.
        view.postOnAnimation {
            view.post {
                if (!view.isAttachedToWindow || !view.hasWindowFocus() || !supported) return@post
                sample?.refresh = if (intervalEffective == 0) "sys" else "skip"
                counter.onCompleted(true, intervalEffective, force) {
                    val start = android.os.SystemClock.uptimeMillis()
                    val ok = full(view)
                    val cost = android.os.SystemClock.uptimeMillis() - start
                    sample?.refresh = (if (ok) "call" else "fail") + cost
                    ok
                }
            }
        }
    }
}

val LocalScreen = staticCompositionLocalOf<ScreenPolicy> { error("Missing screen policy") }

@Composable
fun Choices(labels: List<String>, selected: Int, choose: (Int) -> Unit) {
    val ink = LocalScreen.current.ink
    val touch = LocalUiSize.current.touch
    Row(Modifier.fillMaxWidth().background(if (ink) Color.White else MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(12.dp)).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        labels.forEachIndexed { i, label ->
            val active = selected == i
            val shape = RoundedCornerShape(10.dp)
            Column(Modifier.weight(1f).heightIn(min = touch)
                .background(if (active) MaterialTheme.colorScheme.primary else Color.Transparent, shape)
                .then(if (ink) Modifier.border(1.dp, Color.Black, shape) else Modifier)
                .selectable(selected = active, role = Role.Tab) { if (!active) choose(i) }
                .padding(horizontal = 4.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text(label, fontSize = 13.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                if (active) Box(Modifier.padding(top = 3.dp).width(16.dp).height(2.dp).background(MaterialTheme.colorScheme.onPrimary, RoundedCornerShape(1.dp)))
            }
        }
    }
}

@Composable
fun DeviceControls() {
    val policy = LocalScreen.current
    val view = LocalView.current
    SettingsCard {
        InfoRow("设备", policy.profile.label)
        SettingDivider()
        ChoiceSettingRow("墨水屏优化", InkMode.entries.map { it.label }, policy.mode.ordinal) {
            policy.set(m = InkMode.entries[it])
        }
        SettingDivider()
        ChoiceSettingRow("分页渲染", PageMode.entries.map { it.label }, policy.pageMode.ordinal) {
            policy.choosePages(PageMode.entries[it])
        }
        SettingDivider()
        SwitchRow("单色显示（可选）", policy.monochrome) { policy.set(mono = it) }
        SettingDivider()
        InfoRow("硬件全刷", policy.refreshStatus())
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
