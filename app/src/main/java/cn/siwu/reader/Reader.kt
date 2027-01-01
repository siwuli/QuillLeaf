package cn.siwu.reader

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.util.Log
import android.view.KeyEvent
import android.view.WindowManager
import android.webkit.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Date
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Portable reading settings. UI density, font binaries, ink hardware state and reading positions
 * deliberately do not live in this object, so they can never be uploaded as reading progress.
 */
fun settings(source: JSONObject): JSONObject = JSONObject().apply {
    fun number(k: String, default: Int, min: Int, max: Int) {
        put(k, source.optInt(k, default).coerceIn(min, max))
    }
    number("tone", 0, 0, 4)
    number("font", 0, 0, 3)
    number("size", 20, 13, 42)
    number("height", 18, 10, 30)
    number("space", 0, 0, 24)
    number("edge", 20, 8, 48)
    number("topMargin", 8, 0, 36)
    number("bottomMargin", 8, 0, 36)
    number("zone", 30, 15, 40)
    number("light", -1, -1, 100)
    val legacyBold = source.optBoolean("bold", false)
    val defaultWeight = if (source.has("weight")) 0 else if (legacyBold) 3 else 0
    number("weight", defaultWeight, 0, 3)
    put("bold", getInt("weight") >= 3)
    number("orientation", 0, 0, 2)
    number("turnAnim", 0, 0, 2)
    // rc6 stored one-hand mode as a boolean. Preserve an enabled choice as the
    // physical right-hand layout; the explicit new value is portable as well.
    val storedHand = source.optString("hand", "").takeIf { it == "off" || it == "left" || it == "right" }
    val hand = storedHand ?: if (source.optBoolean("oneHand", false)) "right" else "off"
    put("hand", hand)
    put("oneHand", hand != "off")
    for (k in listOf("scroll", "vertical", "keys", "reverse", "statusBar", "navBar", "keepAwake"))
        put(k, source.optBoolean(k, false))
    for (k in listOf("topBar", "footer", "pageInfo", "clock", "battery"))
        put(k, source.optBoolean(k, true))
    put("fontId", source.optString("fontId", "").takeIf { Regex("^[a-f0-9]{16}$").matches(it) } ?: "")
}

fun readerPageLabel(page: String, percentage: Double): String {
    val current = page.trim()
    val percent = "%.1f%%".format(percentage)
    return if (current.isBlank()) percent else "$current · $percent"
}

fun chapterPreview(starts: List<Pair<Float, String>>, percent: Float, fallback: String): String {
    if (starts.isEmpty()) return fallback
    var name = starts.first().second
    for ((start, label) in starts) {
        if (percent >= start * 100f) name = label else break
    }
    return name.ifBlank { "全书进度" }
}

fun batteryPercent(level: Int, scale: Int): Int {
    if (scale <= 0 || level < 0) return 0
    return ((level.toLong() * 100 + scale / 2) / scale).toInt().coerceIn(0, 100)
}

fun cornerClearancePx(radiusPx: Float, insetPx: Float): Float {
    if (radiusPx <= 0f || insetPx >= radiusPx) return 0f
    val dx = radiusPx - insetPx.coerceAtLeast(0f)
    val inside = (radiusPx * radiusPx - dx * dx).coerceAtLeast(0f)
    return (radiusPx - sqrt(inside)).coerceAtLeast(0f)
}

class Messenger(
    private val receive: (String, JSONObject) -> Unit,
    private val persistPlace: ((JSONObject) -> Boolean)? = null,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var active = true

    fun deactivate() {
        active = false
        mainHandler.removeCallbacksAndMessages(null)
    }

    @JavascriptInterface fun post(raw: String) {
        if (raw.length > 2_000_000) return
        val message = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val type = runCatching { message.getString("type") }.getOrNull() ?: return
        if (type == "turnBegin" || type == "turnSkipped" || type == "turned")
            message.put("receivedMs", android.os.SystemClock.uptimeMillis())
        // Accepted page turns enter the durable queue on this bridge thread,
        // before the UI post. A reader exit can therefore flush the latest
        // accepted position without racing a queued main-thread callback.
        if (type == "place") {
            val value = message.optJSONObject("value")
            if (value?.optBoolean("save") == true) {
                val accepted = runCatching {
                    persistPlace?.invoke(value) ?: true
                }.getOrElse { error ->
                    Log.w("QuillLeaf", "Unable to queue reading progress", error)
                    false
                }
                if (!accepted) Log.w("QuillLeaf", "Reading progress was not accepted (retired or superseded session)")
            }
        }
        mainHandler.post {
            if (!active) return@post
            runCatching { receive(type, message) }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
fun engine(
    ctx: Context,
    file: File,
    receive: (String, JSONObject) -> Unit,
    persistPlace: ((JSONObject) -> Boolean)? = null,
): WebView = ctx.let {
    startupMark("construct")
    ReadingWebView(it)
}.apply {
    startupMark("created")
    layoutParams = android.view.ViewGroup.LayoutParams(-1, -1)
    settings.javaScriptEnabled = true
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.blockNetworkLoads = true
    settings.cacheMode = WebSettings.LOAD_NO_CACHE
    settings.domStorageEnabled = false
    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
    setBackgroundColor(android.graphics.Color.TRANSPARENT)
    webChromeClient = object : WebChromeClient() {
        override fun onConsoleMessage(msg: ConsoleMessage): Boolean {
            if (BuildConfig.DEBUG && (msg.messageLevel() == ConsoleMessage.MessageLevel.ERROR || msg.message().startsWith("Siwu")))
                android.util.Log.i("SiwuEngine", "阅读脚本 " + msg.messageLevel() + " @" + msg.lineNumber())
            return true
        }
    }
    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = r.isForMainFrame || r.url.scheme != "blob"
        override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
            val url = r.url
            val path = url.path.orEmpty().removePrefix("/")
            if (url.scheme == "https" && url.host == "reader.invalid" && r.method == "GET") {
                if (path == "book.epub") return WebResourceResponse("application/epub+zip", null, file.inputStream())
                if (path == "index.html" || path == "reader.js" || path == "annotations.js" || path.matches(Regex("foliate/(vendor/)?[a-z-]+[.]js"))) {
                    runCatching {
                        return WebResourceResponse(if (path.endsWith("js")) "text/javascript" else "text/html", "utf-8", ctx.assets.open(path))
                    }
                }
                // A book cannot request arbitrary APK assets through the font endpoint.
                val bundled = ReaderFace.forAsset(path) != null || ReaderFace.isTextAsset(path)
                if (bundled && url.encodedPath == "/$path" && url.query == null) {
                    startupMark(if (ReaderFace.isTextAsset(path)) "textRequest" else "fontRequest")
                    return WebResourceResponse("font/otf", null, ctx.assets.open(path))
                }
                val fontPath = Regex("^fonts/([a-f0-9]{16})\\.(ttf|otf)$").matchEntire(path)
                if (fontPath != null) {
                    val fontStore = FontStore(ctx)
                    val meta = runCatching { fontStore.resolve(fontPath.groupValues[1]) }.getOrNull()
                    if (fontAssetAllowed(path, meta)) {
                        runCatching {
                            val mime = if (meta!!.format == "otf") "font/otf" else "font/ttf"
                            return WebResourceResponse(mime, null, fontStore.file(meta).inputStream())
                        }
                    }
                }
            }
            return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(byteArrayOf()))
        }
    }
    val bridge = Messenger(receive, persistPlace)
    messenger = bridge
    addJavascriptInterface(bridge, "Siwu")
    startupMark("load")
    loadUrl("https://reader.invalid/index.html")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Reader(
    db: Store,
    b: Book,
    initial: Position,
    config: JSONObject,
    update: (JSONObject) -> Unit,
    exit: () -> Unit
) {
    val activity = androidx.activity.compose.LocalActivity.current as MainActivity
    val context = LocalContext.current
    val fontStore = remember { FontStore(context) }
    val screen = LocalScreen.current
    val keySettings = LocalKeySettings.current
    val ink = config.getBoolean("ink")
    var view by remember { mutableStateOf<WebView?>(null) }
    var panel by rememberSaveable { mutableStateOf("") }
    val backStack = remember { mutableStateOf(listOf<String>()) }
    var advancedStart by rememberSaveable { mutableStateOf("root") }
    var removal by remember { mutableStateOf<JSONObject?>(null) }
    val live = config
    val currentPlace = remember { mutableStateOf(initial.json()) }
    var place by currentPlace
    val chapterTitle = remember { derivedStateOf { currentPlace.value.str("name") } }
    var toc by remember { mutableStateOf(JSONArray()) }
    var results by remember { mutableStateOf(JSONArray()) }
    var marks by remember { mutableStateOf(db.activeAnnotations(b.key)) }
    val interaction = remember { ReaderInteraction() }
    var undo by remember { mutableStateOf<JSONObject?>(null) }
    fun toast(message: String) = android.widget.Toast.makeText(context,message,android.widget.Toast.LENGTH_SHORT).show()
    val mainHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    val progress = remember(db,b.key) {
        db.beginProgress(b) {
            mainHandler.post { toast("进度保存失败，请检查存储空间") }
        }
    }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    val staticDrawCfi = remember(b.key) { arrayOf("") }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var drag by remember { mutableStateOf<Float?>(null) }
    var pendingSeek by remember { mutableStateOf<Long?>(null) }
    var seekSeq by remember { mutableStateOf(0L) }
    var chapterStarts by remember { mutableStateOf<List<Pair<Float, String>>>(emptyList()) }
    var recovering by remember { mutableStateOf(false) }
    var dayTone by rememberSaveable { mutableStateOf(if (config.getInt("tone") !in listOf(2, 4)) config.getInt("tone") else 0) }
    val tone = live.getInt("tone")
    val paper = if (ink) Color.White else readingPaper(tone)
    val darkTone = tone == 2 || tone == 4
    val showStatus = live.getBoolean("statusBar")
    val showNav = live.getBoolean("navBar")
    val showTopInfo = live.optBoolean("topBar", true)
    val showPageInfo = live.optBoolean("pageInfo", true)
    val showClock = live.optBoolean("clock", true)
    val showBattery = live.optBoolean("battery", true)
    val showBottomInfo = live.optBoolean("footer", true) && (showPageInfo || showClock || showBattery)
    val secondary = panel == "toc" || panel == "bookmarks" || panel == "highlights" || panel == "search"
    val showTop = panel == "main" || secondary

    LaunchedEffect(tone) { if (tone !in listOf(2, 4)) dayTone = tone }

    // Resolve only after settings migration. The portable config keeps its existing slot and id.
    val fastPages = screen.fastPages && !live.getBoolean("scroll")
    val scanPictures = screen.supported && screen.intervalEffective != 0 && screen.picture
    val reduceMotion = runCatching {
        android.provider.Settings.Global.getFloat(
            context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f
        ) == 0f
    }.getOrDefault(false)
    val engineConfig = remember(live, fontStore, fastPages, scanPictures, screen.traceEnabled, reduceMotion) {
        readerFontConfig(live, fontStore.resolve(live.str("fontId")))
            .put("fastPages", fastPages).put("scanPictures", scanPictures).put("turnTrace", screen.traceEnabled)
            .put("reduceMotion", reduceMotion)
    }

    fun command(type: String, arg: Any) {
        view?.evaluateJavascript(
            "window.reader?.(" + JSONObject.quote(type) + "," + (if (arg is String) JSONObject.quote(arg) else arg.toString()) + ")",
            null
        )
    }
    fun clearInteraction() {
        interaction.reset()
        command("clearSelection",true)
        (view as? ReadingWebView)?.finishSelection()
    }
    fun closePanels() {
        panel = ""
        backStack.value = emptyList()
        // A closed preview is not a pending UI transaction anymore. The JS
        // coordinator still finishes or supersedes the seek deterministically.
        drag = null
        pendingSeek = null
    }
    fun open(next: String) {
        if (interaction.busy) clearInteraction()
        backStack.value = backStack.value + panel
        if (next == "search") {
            searching = false
            searched = false
        }
        panel = next
    }
    fun back() {
        if (removal != null) {
            removal = null
            return
        }
        if (interaction.busy) {
            clearInteraction()
            return
        }
        if (backStack.value.isNotEmpty()) {
            panel = backStack.value.last()
            backStack.value = backStack.value.dropLast(1)
            return
        }
        when (panel) {
            "" -> exit()
            "main" -> panel = ""
            "advanced" -> panel = "main"
            else -> panel = "main"
        }
    }
    fun drawingData(rows:JSONArray) = JSONArray(rows.objects().filter { it.optBoolean("highlight") }.map {
        JSONObject().put("highlight",true).put("id",it.str("id")).put("href",it.str("href"))
            .put("style",it.str("style")).put("color",it.optInt("color",0))
    })
    fun changeMark(mark:JSONObject,remove:Boolean):Boolean {
        val updated = runCatching { db.updateMark(b.key,mark,remove) }.getOrElse {
            toast("保存失败，请检查存储空间")
            return false
        }
        marks = updated
        command("marks", drawingData(marks))
        return true
    }
    fun saveMark(mark:JSONObject) {
        if (!changeMark(mark,false)) return
        undo = null
        clearInteraction()
    }
    fun removeMark(mark:JSONObject) {
        if (!changeMark(mark,true)) return
        undo = mark
        removal = null
        clearInteraction()
    }
    fun toggleBookmark() {
        val cfi = place.str("cfi")
        if (cfi.isBlank()) return
        val existing = marks.objects().find { it.str("href") == cfi && !it.optBoolean("highlight") }
        if (existing == null) saveMark(
            JSONObject()
                .put("name", place.str("name") + " · " + ("%.1f%%".format(place.optDouble("percentage"))))
                .put("href", cfi)
        ) else removal = existing
    }
    fun toggleNight() {
        val next = JSONObject(live.toString())
        if (darkTone) next.put("tone", dayTone)
        else {
            dayTone = tone
            next.put("tone", 2)
        }
        update(settings(next))
    }

    fun finishTrace(value: JSONObject?, changed: Boolean): TurnSample? {
        if (!screen.traceEnabled || value == null) return null
        val row = screen.timings.find(value.optInt("id")) ?: return null
        row.changed = changed
        row.finish = android.os.SystemClock.uptimeMillis()
        row.queue = value.optInt("queue", -1)
        row.recovery = value.optInt("recovery", -1)
        row.nav = value.optInt("nav", -1)
        row.range = value.optInt("range", -1)
        row.waitFrame = value.optInt("waitFrame", -1)
        row.cacheHit = when {
            !value.has("cache") || value.isNull("cache") -> -1
            value.optBoolean("cache") -> 1
            else -> 0
        }
        row.prepareMs = value.optInt("prepare", -1)
        row.generation = value.optInt("generation", -1)
        row.cfiMs = value.optInt("cfi", -1)
        row.cfiPrepared = value.optBoolean("cfiPrepared", false)
        row.commitMs = value.optInt("commit", -1)
        return row
    }
    fun handle(type: String, msg: JSONObject) {
        when (type) {
            "boot" -> {
                startupMark("boot")
                command(
                    "start",
                    JSONObject().put("measure",BuildConfig.DEBUG).put("session",interaction.session).put("config", engineConfig).put(
                        "location", initial.json().apply {
                            val anchor = db.obj("anchor:" + b.key)
                            if (initial.cfi == anchor.str("cfi")) put("signature", anchor.str("signature")).put("page", anchor.str("page"))
                        }
                    ).put("bookmarks", drawingData(marks))
                )
            }
            "measure" -> if (BuildConfig.DEBUG) {
                when (msg.optInt("value")) {
                    1 -> startupMark("epub")
                    2 -> startupMark("unpacked")
                    3 -> startupMark("chapter")
                    4 -> startupMark("fonts")
                }
            }
            "ready" -> {
                startupMark("ready")
                view?.markReadableFrame()
                loading = false
                recovering = false
                db.put("opened", b.key)
            }
            "place" -> {
                val value = msg.getJSONObject("value")
                place = value
                val web = view as? ReadingWebView
                val cfi = value.optString("cfi")
                val liveTurn = msg.optBoolean("liveTurn")
                // The new CFI is queued and the DOM position committed. Start one
                // traversal now. Chromium's own damage supplies any newer frame.
                if (web != null && screen.fastPages && msg.optBoolean("staticPage")) {
                    if (liveTurn) {
                        staticDrawCfi[0] = cfi
                        web.invalidate()
                    } else if (value.optBoolean("save") && cfi != staticDrawCfi[0]) {
                        staticDrawCfi[0] = cfi
                        web.invalidate()
                    }
                }
                if (screen.traceEnabled && value.optBoolean("save") && msg.optBoolean("staticPage")) {
                    val sample = screen.timings.find(msg.optInt("traceId"))
                    if (sample != null && web != null && web.drawSamples.size < 12) web.drawSamples.add(sample)
                }
            }
            "turnBegin" -> if (screen.traceEnabled) {
                val v = view as? ReadingWebView ?: return
                val payload = msg.optJSONObject("value") ?: return
                v.drawSamples.clear()
                v.callbackDrawSamples.clear()
                val id = payload.optInt("id")
                val row = if (id < 0) screen.timings.touch(id, v.lastUp, v.lastDispatch)
                    else screen.timings.find(id) ?: return
                row.js = msg.optLong("receivedMs")
                row.static = payload.optBoolean("static")
            }
            "turnSkipped" -> finishTrace(msg.optJSONObject("value"), false)
            "turned" -> msg.optJSONObject("value")?.let {
                if (it.optBoolean("changed")) {
                    val sample = finishTrace(it.optJSONObject("trace"), true)
                    val web = view as? ReadingWebView ?: return
                    val chapter = it.optBoolean("chapterChanged")
                    val picture = it.optBoolean("picture")
                    val direct = it.optBoolean("staticPage") && screen.fastPages
                    web.presentPage(direct && screen.supported && screen.intervalEffective != 0, sample) {
                        screen.completedTurn(web, chapter, picture, sample)
                    }
                }
            }
            "interaction" -> msg.optJSONObject("value")?.let {
                if (interaction.accept(it) && it.str("phase")=="idle") (view as? ReadingWebView)?.finishSelection()
            }
            "annotationError" -> toast("部分标记未能定位，请在划线列表中查看")
            "selectionLimit" -> toast("选文过长，请分段选择")
            "toc" -> toc = msg.getJSONArray("value")
            "chapters" -> chapterStarts = msg.getJSONArray("value").objects().mapNotNull { item ->
                runCatching { item.optDouble("fraction").toFloat() to item.optString("name") }.getOrNull()
            }
            "navResult" -> msg.optJSONObject("value")?.let { value ->
                val id = value.optLong("id", -1L)
                if (pendingSeek != null && pendingSeek == id) {
                    pendingSeek = null
                    drag = null
                    if (value.optBoolean("ok")) closePanels()
                    else toast("跳转失败，已保留原阅读位置")
                }
            }
            "recovering" -> recovering = true
            "recovered" -> recovering = false
            "navFatal" -> {
                recovering = false
                loading = false
                pendingSeek = null
                drag = null
                error = "阅读引擎未能恢复，请返回重试"
            }
            "bar" -> if (panel == "") panel = "main" else if (panel != "advanced") closePanels()
            "results" -> {
                results = msg.getJSONArray("value")
                searching = false
                searched = true
            }
            "error" -> {
                error = "阅读引擎未能完成操作"
                loading = false
                searching = false
                searched = true
            }
        }
    }

    BackHandler { back() }
    LaunchedEffect(panel,loading) { if (!loading) command("panel",panel.isNotEmpty()) }
    LaunchedEffect(undo) { if (undo!=null) { delay(6000); undo=null } }
    val window = activity.window
    val controller = remember(window) { WindowCompat.getInsetsController(window, window.decorView) }
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner, progress) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && !progress.flush(2000L)) {
                Log.w("QuillLeaf", "Reading progress flush timed out while stopping")
                mainHandler.post { toast("进度保存失败，请检查存储空间") }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(Unit) {
        onDispose {
            activity.inputTrace = null
            // A reader visit only retires its own session. The Store-owned,
            // per-book queue remains available to the next visit.
            (view as? ReadingWebView)?.apply {
                messenger?.deactivate()
                messenger = null
                drawSamples.clear()
                callbackDrawSamples.clear()
            }
            if (!progress.closeAndFlush(2000L)) {
                Log.w("QuillLeaf", "Reading progress flush failed while closing")
                mainHandler.post { toast("进度保存失败，请检查存储空间") }
            }
            activity.readerKeySession = null
            controller.show(WindowInsetsCompat.Type.systemBars())
            window.attributes = window.attributes.apply { screenBrightness = -1f }
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            view?.apply {
                (this as? ReadingWebView)?.finishSelection()
                stopLoading()
                removeJavascriptInterface("Siwu")
                destroy()
            }
        }
    }
    LaunchedEffect(view, fastPages, paper) {
        // Avoid blending the entire WebView with a duplicate paper surface.
        view?.setBackgroundColor(if (fastPages) paper.toArgb() else android.graphics.Color.TRANSPARENT)
    }
    LaunchedEffect(view, screen.traceEnabled) {
        (view as? ReadingWebView)?.tracing = screen.traceEnabled
        activity.inputTrace = if (screen.traceEnabled) screen.timings::input else null
    }
    LaunchedEffect(engineConfig, loading) {
        if (!loading) command("config", engineConfig)
    }
    LaunchedEffect(live, panel, interaction.busy, removal, loading, error, keySettings.volumeOverride) {
        val light = live.getInt("light")
        window.attributes = window.attributes.apply {
            screenBrightness = if (light < 0) -1f else light.coerceAtLeast(2) / 100f
        }
        activity.readerKeySession = if (!loading && error.isEmpty() && panel == "" && !interaction.busy && removal == null)
            ReaderKeySession(
                { forward, input, dispatch ->
                    if (screen.traceEnabled) {
                        val sample = screen.timings.key(input, dispatch, android.os.SystemClock.uptimeMillis())
                        command("turn", JSONObject().put("forward", forward).put("id", sample.id))
                    } else command("turn", forward)
                },
                allowDpad = !live.getBoolean("scroll"),
                volumeEnabled = keySettings.volumeEnabled(screen.recognizedEreader, live.getBoolean("keys")),
            ) else null
    }
    LaunchedEffect(showStatus, showNav, darkTone) {
        controller.isAppearanceLightStatusBars = !darkTone
        controller.isAppearanceLightNavigationBars = !darkTone
        if (showStatus) controller.show(WindowInsetsCompat.Type.statusBars()) else controller.hide(WindowInsetsCompat.Type.statusBars())
        if (showNav) controller.show(WindowInsetsCompat.Type.navigationBars()) else controller.hide(WindowInsetsCompat.Type.navigationBars())
    }
    DisposableEffect(live.getBoolean("keepAwake")) {
        if (live.getBoolean("keepAwake")) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    DisposableEffect(live.getInt("orientation")) {
        activity.requestedOrientation = when (live.getInt("orientation")) {
            1 -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            2 -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        onDispose { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
    LaunchedEffect(Unit) {
        delay(15_000)
        if (loading) {
            error = "打开超时，请检查 EPUB 和系统 WebView"
            loading = false
        }
    }

    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val windowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val systemLeftPx = windowInsets.getLeft(density, layoutDirection)
    val systemTopPx = windowInsets.getTop(density)
    val systemRightPx = windowInsets.getRight(density, layoutDirection)
    val systemBottomPx = windowInsets.getBottom(density)
    val layout = ReaderLayout.from(live, context.resources.displayMetrics.density, with(density) { 14.sp.roundToPx() })
    val edgePx = layout.edge
    var cornerRadii by remember { mutableStateOf(CornerRadii()) }
    fun refreshCornerRadii() {
        val next = readCornerRadii(activity.window)
        if (next != cornerRadii) cornerRadii = next
    }
    LaunchedEffect(showStatus, showNav) {
        delay(64)
        refreshCornerRadii()
    }
    val leftContentInsetPx = systemLeftPx + edgePx
    val rightContentInsetPx = systemRightPx + edgePx
    val cornerTopPx = max(
        cornerClearancePx(cornerRadii.topLeft, leftContentInsetPx.toFloat()),
        cornerClearancePx(cornerRadii.topRight, rightContentInsetPx.toFloat())
    ).roundToInt()
    val cornerBottomPx = max(
        cornerClearancePx(cornerRadii.bottomLeft, leftContentInsetPx.toFloat()),
        cornerClearancePx(cornerRadii.bottomRight, rightContentInsetPx.toFloat())
    ).roundToInt()
    val safeTopPx = layout.safe(systemTopPx, cornerTopPx)
    val safeBottomPx = layout.safe(systemBottomPx, cornerBottomPx)
    val safeArea = with(density) {
        PaddingValues(
            start = systemLeftPx.toDp(), top = safeTopPx.toDp(),
            end = systemRightPx.toDp(), bottom = safeBottomPx.toDp()
        )
    }
    val barHorizontal = with(density) { edgePx.toDp() }
    val infoBarHeight = with(density) { layout.bar.toDp() }
    val infoColor = if (ink) Color.Black else if (darkTone) Color(0xFFB9B7B1) else Color(0xFF575751)
    val immersive = panel == "" && !loading && error.isEmpty()
    BoxWithConstraints(
        Modifier.fillMaxSize().onConsumedWindowInsetsChanged {
            refreshCornerRadii()
        }.background(paper)
    ) {
        val boxWidth = maxWidth
        val boxHeight = maxHeight
        val touch = LocalUiSize.current.touch
        val landscape = boxWidth > boxHeight || boxHeight < 420.dp
        val scrimActive = panel == "main" || secondary
        val panelTop = with(density) { safeTopPx.toDp() }
        val panelBottom = with(density) { safeBottomPx.toDp() }
        val panelEnd = with(density) { systemRightPx.toDp() }
        Column(Modifier.fillMaxSize().padding(safeArea)) {
            if (showTopInfo) {
                Box(
                    Modifier.fillMaxWidth().height(infoBarHeight).padding(horizontal = barHorizontal),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (immersive) Text(
                        chapterTitle.value.ifBlank { b.title }, Modifier.fillMaxWidth(),
                        fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = infoColor
                    )
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(
                top = with(density) { layout.before.toDp() }, bottom = with(density) { layout.after.toDp() }
            )) {
                AndroidView(
                    factory = { ctx ->
                        engine(ctx, db.file(b), ::handle, { value -> progress.submit(value.toString()) })
                            .also { view = it }
                    },
                    modifier = Modifier.fillMaxSize()
                )
                if (loading) Text("正在排版…", Modifier.align(Alignment.Center))
                if (recovering && !loading) Surface(
                    Modifier.align(Alignment.Center),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 0.dp,
                    shadowElevation = if (ink) 0.dp else 2.dp
                ) {
                    Text("正在恢复阅读位置…", Modifier.padding(horizontal = 16.dp, vertical = 10.dp), fontSize = 14.sp)
                }
                if (immersive && removal==null) interaction.anchor?.let { rect ->
                    AnnotationTools(b.key,rect,marks.objects(),ink,::saveMark,
                        { if(it.str("note").isEmpty()) removeMark(it) else removal=it },
                        { interaction.note(it); command("clearSelection",true); (view as? ReadingWebView)?.finishSelection() },
                        ::clearInteraction)
                }
            }
            if (showBottomInfo) {
                Box(
                    Modifier.fillMaxWidth().height(infoBarHeight).padding(horizontal = barHorizontal),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (immersive) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        if (showPageInfo) PageStatus(currentPlace, infoColor, Modifier.weight(1f))
                        else Spacer(Modifier.weight(1f))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (showClock) ReaderClock(infoColor)
                            if (showBattery) ReaderBattery(infoColor)
                        }
                    }
                }
            }
        }

        if (error != "") Surface(Modifier.align(Alignment.Center)) {
            Column(Modifier.padding(24.dp)) {
                Text(error)
                TextButton(exit) { Text("返回书库") }
            }
        }

        if (scrimActive) {
            Box(
                Modifier.fillMaxSize().pointerInput(panel) {
                    detectTapGestures(onTap = { closePanels() })
                }
            )
        }

        if (showTop) {
            Surface(
                Modifier.fillMaxWidth().align(Alignment.TopCenter)
                    .padding(top = with(density) { safeTopPx.toDp() }),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 0.dp,
                shadowElevation = if (ink) 0.dp else 1.dp
            ) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = touch).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton({ exit() }, Modifier.size(touch)) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, "退出阅读", Modifier.size(22.dp))
                    }
                    val chapter = place.str("name").ifBlank { b.title }
                    Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                        Text(
                            chapter, fontSize = 15.sp, lineHeight = 20.sp,
                            fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        if (chapter.trim() != b.title.trim()) Text(
                            b.title, fontSize = 12.sp, lineHeight = 16.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    val cfi = place.str("cfi")
                    val bookmarked = marks.objects().any { it.str("href") == cfi && !it.optBoolean("highlight") }
                    IconToggleButton(bookmarked, { toggleBookmark() }, Modifier.size(touch), enabled = cfi.isNotEmpty()) {
                        Icon(
                            if (bookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                            if (bookmarked) "移除书签" else "添加书签", Modifier.size(22.dp)
                        )
                    }
                }
            }
        }

        if (panel == "main") {
            ReaderPanel(
                landscape, boxWidth, boxHeight, panelTop, panelBottom, panelEnd,
                fraction = .68f, bottomInset = showNav, ink = ink
            ) {
                Column(
                    Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = touch),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val dragging = drag != null
                        val shownPercent = (drag ?: place.optDouble("percentage", 0.0).toFloat()).coerceIn(0f, 100f)
                        val locationLabel = if (dragging)
                            chapterPreview(chapterStarts, shownPercent, place.str("name"))
                        else place.str("page").ifBlank { "全书进度" }
                        Text(
                            locationLabel, Modifier.width(92.dp),
                            fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        Slider(
                            shownPercent, {
                                // A fresh drag supersedes an in-flight seek: the JS
                                // coordinator keeps only the latest explicit target,
                                // so an older navResult must not close this preview.
                                pendingSeek = null
                                drag = it.coerceIn(0f, 100f)
                            },
                            Modifier.weight(1f).heightIn(min = touch).padding(horizontal = 8.dp)
                                .semantics { contentDescription = "阅读进度" },
                            valueRange = 0f..100f,
                            enabled = !recovering,
                            onValueChangeFinished = {
                                drag?.let { target ->
                                    val id = ++seekSeq
                                    pendingSeek = id
                                    drag = target
                                    command(
                                        "fraction",
                                        JSONObject().put("fraction", target / 100f).put("id", id)
                                    )
                                }
                            }
                        )
                        Text(
                            "%.1f%%".format(shownPercent),
                            Modifier.width(48.dp), fontSize = 12.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.End
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            { command("chapter", false); closePanels() },
                            Modifier.weight(1f).heightIn(min = touch),
                            enabled = place.optBoolean("hasPrev", false)
                        ) {
                            Icon(Icons.Outlined.SkipPrevious, null, Modifier.size(22.dp))
                            Text("上一章", Modifier.padding(start = 4.dp), fontSize = 14.sp)
                        }
                        VerticalDivider(Modifier.height(24.dp))
                        TextButton(
                            { command("chapter", true); closePanels() },
                            Modifier.weight(1f).heightIn(min = touch),
                            enabled = place.optBoolean("hasNext", false)
                        ) {
                            Text("下一章", Modifier.padding(end = 4.dp), fontSize = 14.sp)
                            Icon(Icons.Outlined.SkipNext, null, Modifier.size(22.dp))
                        }
                    }
                    QuickReadingControls(
                        live,
                        onChange = { next -> update(settings(next)) }
                    )
                    HorizontalDivider(
                        Modifier.padding(vertical = 2.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .55f)
                    )
                }
                HorizontalDivider(
                    Modifier.padding(top = 4.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .55f)
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    MainMenuEntry("目录", Icons.AutoMirrored.Outlined.MenuBook) { open("toc") }
                    MainMenuEntry("搜索", Icons.Outlined.Search) { open("search") }
                    MainMenuEntry(if (darkTone) "日间" else "夜间", if (darkTone) Icons.Outlined.LightMode else Icons.Outlined.DarkMode) { toggleNight() }
                    MainMenuEntry("阅读设置", Icons.Outlined.Tune) {
                        advancedStart = "root"
                        open("advanced")
                    }
                }
            }
        }

        if (secondary) {
            ReaderPanel(
                landscape, boxWidth, boxHeight, panelTop, panelBottom, panelEnd,
                fraction = .72f, bottomInset = showNav, ink = ink, applyIme = panel == "search"
            ) {
                if (panel == "search") {
                    Row(Modifier.fillMaxWidth().heightIn(min = touch), verticalAlignment = Alignment.CenterVertically) {
                        Text("搜索全书", Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 24.sp)
                        TextButton({ open("bookmarks") }) { Text("书签") }
                        TextButton({ closePanels() }) { Text("关闭") }
                    }
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            query, { value -> query = value; searched = false; searching = false },
                            Modifier.weight(1f), singleLine = true,
                            placeholder = { Text("输入关键词") }
                        )
                        TextButton(
                            {
                                searching = true
                                searched = false
                                results = JSONArray()
                                command("search", query)
                            },
                            enabled = query.isNotBlank() && !searching
                        ) { Text(if (searching) "查找中" else "查找") }
                    }
                } else {
                    Row(Modifier.fillMaxWidth().heightIn(min = touch), verticalAlignment = Alignment.CenterVertically) {
                        val tabs = listOf("目录", "书签", "划线")
                        val names = listOf("toc", "bookmarks", "highlights")
                        Box(Modifier.weight(1f)) {
                            Choices(tabs, names.indexOf(panel)) { panel = names[it] }
                        }
                        IconButton({ open("search") }, Modifier.size(touch)) {
                            Icon(Icons.Outlined.Search, "搜索全书", Modifier.size(22.dp))
                        }
                        TextButton({ closePanels() }) { Text("关闭") }
                    }
                }
                val entries = when (panel) {
                    "toc" -> toc.objects()
                    "search" -> results.objects()
                    "bookmarks" -> marks.objects().filter { !it.optBoolean("highlight") }
                    else -> marks.objects().filter { it.optBoolean("highlight") }
                }
                val current = if (panel == "toc") entries.indexOfFirst { it.str("name").trim() == place.str("name").trim() } else -1
                val listModifier = Modifier.fillMaxWidth().weight(1f)
                key(panel) {
                    LazyColumn(
                        listModifier,
                        state = rememberLazyListState((current - 2).coerceAtLeast(0))
                    ) {
                        if (entries.isEmpty()) item {
                            Text(
                                when (panel) {
                                    "search" -> when {
                                        searching -> "正在搜索…"
                                        !searched -> "输入关键词搜索全书"
                                        else -> "没有找到匹配内容"
                                    }
                                    "toc" -> "暂无目录"
                                    "bookmarks" -> "暂无书签"
                                    else -> "暂无划线"
                                },
                                Modifier.padding(18.dp), fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        itemsIndexed(entries) { index, item ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (index == current) Icon(
                                    Icons.AutoMirrored.Outlined.MenuBook, "当前章节", Modifier.size(22.dp),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    listOf(item.str("name"),item.str("note")).filter(String::isNotBlank).joinToString("\n"), Modifier.weight(1f).heightIn(min = touch).clickable(role = Role.Button) {
                                        command("jump", item.str("href"))
                                        closePanels()
                                    }.padding(horizontal = 10.dp, vertical = 8.dp),
                                    fontWeight = if (index == current) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 3, overflow = TextOverflow.Ellipsis, fontSize = 15.sp
                                )
                                if (panel == "bookmarks" || panel == "highlights") IconButton(
                                    { removal = item }, Modifier.size(touch)
                                ) { Icon(Icons.Outlined.MoreHoriz, "管理记录", Modifier.size(22.dp)) }
                            }
                        }
                    }
                }
            }
        }

        if (panel == "advanced") {
            Surface(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), color = MaterialTheme.colorScheme.background) {
                ReadingSettingsFlow(
                    db, live,
                    onChange = { next -> update(settings(next)) },
                    onBack = ::back,
                    startRoute = advancedStart
                )
            }
        }

        interaction.draft?.let { NoteEditor(it,::saveMark,::clearInteraction) }
        if (!interaction.busy) undo?.let { deleted ->
            Surface(Modifier.align(Alignment.BottomCenter).padding(bottom=panelBottom+12.dp)
                .border(1.dp,MaterialTheme.colorScheme.outline,RoundedCornerShape(12.dp)),
                shape=RoundedCornerShape(12.dp)) {
                Row(Modifier.padding(horizontal=14.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text("已移除")
                    TextButton({ saveMark(deleted) }) { Text("撤销") }
                }
            }
        }
        removal?.let { target ->
            Surface(
                Modifier.fillMaxWidth().align(Alignment.BottomCenter)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 0.dp,
                shadowElevation = if (ink) 0.dp else 2.dp
            ) {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 8.dp).navigationBarsPadding(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(if(target.str("note").isNotEmpty()) "移除划线和笔记？" else if (target.optBoolean("highlight")) "移除这条划线？" else "移除此书签？", Modifier.weight(1f))
                    TextButton({ removal = null }) { Text("取消") }
                    TextButton({ removeMark(target) }) { Text("移除") }
                }
            }
        }
    }
}

private data class CornerRadii(
    val topLeft: Float = 0f,
    val topRight: Float = 0f,
    val bottomLeft: Float = 0f,
    val bottomRight: Float = 0f
)

private fun readCornerRadii(window: android.view.Window): CornerRadii {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return CornerRadii()
    val insets = window.decorView.rootWindowInsets ?: return CornerRadii()
    fun radius(position: Int): Float =
        insets.getRoundedCorner(position)?.radius?.toFloat() ?: 0f
    return CornerRadii(
        topLeft = radius(android.view.RoundedCorner.POSITION_TOP_LEFT),
        topRight = radius(android.view.RoundedCorner.POSITION_TOP_RIGHT),
        bottomLeft = radius(android.view.RoundedCorner.POSITION_BOTTOM_LEFT),
        bottomRight = radius(android.view.RoundedCorner.POSITION_BOTTOM_RIGHT)
    )
}

private data class BatteryInfo(val percent: Int, val charging: Boolean)

private fun batteryInfo(intent: Intent?): BatteryInfo {
    if (intent == null) return BatteryInfo(0, false)
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
    val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
    return BatteryInfo(
        batteryPercent(level, scale),
        status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
    )
}

@Composable
private fun PageStatus(position: State<JSONObject>, color: Color, modifier: Modifier) {
    // Read progress inside this restart scope, not around the WebView and panels.
    val place = position.value
    Text(readerPageLabel(place.str("page"), place.optDouble("percentage", 0.0)),
        modifier, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1,
        overflow = TextOverflow.Ellipsis, color = color)
}

@Composable
private fun ReaderClock(color: Color) {
    val context = LocalContext.current
    var now by remember { mutableStateOf(Date()) }
    LaunchedEffect(Unit) {
        while (isActive) {
            val current = Date()
            now = current
            val wait = (60_000L - current.time % 60_000L).coerceAtLeast(200L)
            delay(wait)
        }
    }
    Text(
        DateFormat.getTimeFormat(context).format(now),
        fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, color = color
    )
}

@Composable
private fun ReaderBattery(color: Color) {
    val context = LocalContext.current
    var info by remember {
        mutableStateOf(batteryInfo(context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))))
    }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                info = batteryInfo(intent)
            }
        }
        val sticky = ContextCompat.registerReceiver(
            context, receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            ContextCompat.RECEIVER_EXPORTED
        )
        if (sticky != null) info = batteryInfo(sticky)
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    val icon = when {
        info.charging -> Icons.Outlined.BatteryChargingFull
        info.percent <= 15 -> Icons.Outlined.BatteryAlert
        else -> Icons.Outlined.BatteryFull
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(13.dp), tint = color)
        Text(
            "${info.percent}%", Modifier.padding(start = 3.dp),
            fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, color = color
        )
    }
}

@Composable
private fun BoxScope.ReaderPanel(
    landscape: Boolean,
    boxWidth: Dp,
    boxHeight: Dp,
    safeTop: Dp,
    safeBottom: Dp,
    systemEnd: Dp,
    fraction: Float,
    bottomInset: Boolean,
    ink: Boolean,
    applyIme: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = if (landscape) RoundedCornerShape(16.dp)
        else RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    val sideWidth = minOf(336.dp / LocalUiSize.current.scale, (boxWidth - 24.dp).coerceAtLeast(240.dp))
    val placement = if (landscape) {
        Modifier.align(Alignment.CenterEnd)
            .padding(top = safeTop + 8.dp, bottom = safeBottom + 8.dp, end = systemEnd + 8.dp)
            .width(sideWidth).fillMaxHeight()
    } else {
        Modifier.align(Alignment.BottomCenter)
            .then(if (boxWidth > 640.dp) Modifier.width(640.dp) else Modifier.fillMaxWidth())
            .height((boxHeight * fraction).coerceAtLeast(220.dp))
    }
    Surface(
        modifier = placement.then(if (applyIme) Modifier.imePadding() else Modifier),
        shape = shape,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
        shadowElevation = if (ink) 0.dp else 2.dp,
        border = if (ink) BorderStroke(1.dp, Color.Black) else null
    ) {
        Column(
            Modifier.fillMaxSize()
                .then(if (bottomInset && !landscape) Modifier.navigationBarsPadding() else Modifier)
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
            content = content
        )
    }
}

@Composable
private fun RowScope.MainMenuEntry(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    val touch = LocalUiSize.current.touch
    Column(
        Modifier.weight(1f).heightIn(min = touch).clickable(role = Role.Button, onClick = onClick).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurface)
        Text(label, Modifier.padding(top = 4.dp), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
    }
}
