package cn.siwu.reader

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ActivityInfo
import android.view.KeyEvent
import android.view.WindowManager
import android.webkit.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File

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
    number("edge", 24, 8, 48)
    number("zone", 30, 15, 40)
    number("light", -1, -1, 100)
    val legacyBold = source.optBoolean("bold", false)
    val defaultWeight = if (source.has("weight")) 0 else if (legacyBold) 3 else 0
    number("weight", defaultWeight, 0, 3)
    put("bold", getInt("weight") >= 3)
    number("orientation", 0, 0, 2)
    for (k in listOf("scroll", "vertical", "keys", "reverse", "oneHand", "statusBar", "navBar", "keepAwake"))
        put(k, source.optBoolean(k, false))
    for (k in listOf("footer", "pageInfo")) put(k, source.optBoolean(k, true))
    put("fontId", source.optString("fontId", "").takeIf { Regex("^[a-f0-9]{16}$").matches(it) } ?: "")
}

class Messenger(private val view: WebView, private val receive: (String, JSONObject) -> Unit) {
    @JavascriptInterface fun post(raw: String) {
        if (raw.length > 2_000_000) return
        view.post {
            runCatching {
                val message = JSONObject(raw)
                receive(message.getString("type"), message)
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
fun engine(ctx: Context, file: File, receive: (String, JSONObject) -> Unit): WebView = WebView(ctx).apply {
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
                android.util.Log.i("SiwuEngine", "阅读脚本：" + msg.message() + " @" + msg.lineNumber())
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
                if (path == "index.html" || path == "reader.js" || path.matches(Regex("foliate/(vendor/)?[a-z-]+[.]js"))) {
                    runCatching {
                        return WebResourceResponse(if (path.endsWith("js")) "text/javascript" else "text/html", "utf-8", ctx.assets.open(path))
                    }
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
    addJavascriptInterface(Messenger(this, receive), "Siwu")
    loadUrl("https://reader.invalid/index.html")
}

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
    val ink = config.getBoolean("ink")
    var view by remember { mutableStateOf<WebView?>(null) }
    var panel by rememberSaveable { mutableStateOf("") }
    val backStack = remember { mutableStateOf(listOf<String>()) }
    var advancedStart by rememberSaveable { mutableStateOf("root") }
    var removal by remember { mutableStateOf<JSONObject?>(null) }
    val live = config
    var place by remember { mutableStateOf(initial.json()) }
    var toc by remember { mutableStateOf(JSONArray()) }
    var results by remember { mutableStateOf(JSONArray()) }
    var marks by remember { mutableStateOf(db.list("marks:" + b.key)) }
    var selection by remember { mutableStateOf<JSONObject?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var drag by remember { mutableStateOf<Float?>(null) }
    var dayTone by rememberSaveable { mutableStateOf(if (config.getInt("tone") !in listOf(2, 4)) config.getInt("tone") else 0) }
    val tone = live.getInt("tone")
    val darkTone = tone == 2 || tone == 4
    val showStatus = live.getBoolean("statusBar")
    val showNav = live.getBoolean("navBar")
    val secondary = panel == "toc" || panel == "bookmarks" || panel == "highlights" || panel == "search"
    val showTop = panel == "main" || secondary

    LaunchedEffect(tone) { if (tone !in listOf(2, 4)) dayTone = tone }

    // Only the portable font id is stored in config. The WebView receives an exact whitelisted URL
    // for the registered app-private file and nothing else; missing files simply fall back.
    val engineConfig = remember(live, fontStore) {
        JSONObject(live.toString()).apply {
            val meta = fontStore.resolve(str("fontId"))
            if (meta != null) {
                put("fontUrl", "https://reader.invalid/fonts/" + meta.file)
                put("fontFormat", if (meta.format == "otf") "opentype" else "truetype")
            }
        }
    }

    fun command(type: String, arg: Any) {
        view?.evaluateJavascript(
            "window.reader?.(" + JSONObject.quote(type) + "," + (if (arg is String) JSONObject.quote(arg) else arg.toString()) + ")",
            null
        )
    }
    fun closePanels() {
        panel = ""
        backStack.value = emptyList()
    }
    fun open(next: String) {
        backStack.value = backStack.value + panel
        panel = next
    }
    fun back() {
        if (removal != null) {
            removal = null
            return
        }
        if (panel == "settings") {
            closePanels()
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
            "advanced" -> panel = "settings"
            else -> panel = "main"
        }
    }
    fun changeMarks(items: List<JSONObject>) {
        marks = JSONArray(items)
        db.put("marks:" + b.key, marks)
        if (db.get("davOn") == "1") db.schedule()
        command("marks", marks)
    }
    fun toggleBookmark() {
        val cfi = place.str("cfi")
        if (cfi.isBlank()) return
        val existing = marks.objects().find { it.str("href") == cfi && !it.optBoolean("highlight") }
        if (existing == null) changeMarks(
            marks.objects() + JSONObject()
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

    fun handle(type: String, msg: JSONObject) {
        when (type) {
            "boot" -> command(
                "start",
                JSONObject().put("config", engineConfig).put(
                    "location", initial.json().apply {
                        val anchor = db.obj("anchor:" + b.key)
                        if (initial.cfi == anchor.str("cfi")) put("signature", anchor.str("signature")).put("page", anchor.str("page"))
                    }
                ).put("bookmarks", marks)
            )
            "ready" -> {
                loading = false
                db.put("opened", b.key)
            }
            "place" -> {
                place = msg.getJSONObject("value")
                if (place.optBoolean("save")) {
                    val section = place.str("section")
                    view?.let {
                        screen.completed(
                            it, b.key + ":" + section + ":" + place.str("page"),
                            place.optBoolean("chapterChanged"), place.optBoolean("picture")
                        )
                    }
                    db.put("anchor:" + b.key, place)
                    db.save(b, Position.parse(place))
                }
            }
            "selection" -> selection = msg.optJSONObject("value")
            "toc" -> toc = msg.getJSONArray("value")
            "bar" -> if (panel == "") panel = "main" else if (panel != "advanced") closePanels()
            "results" -> {
                results = msg.getJSONArray("value")
                searching = false
            }
            "error" -> {
                error = "阅读引擎未能完成操作"
                loading = false
                searching = false
            }
        }
    }

    BackHandler { back() }
    val window = activity.window
    val controller = remember(window) { WindowCompat.getInsetsController(window, window.decorView) }

    DisposableEffect(Unit) {
        val original = window.callback
        val callback = object : android.view.Window.Callback by original {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean =
                activity.handleTurn(event) || original.dispatchKeyEvent(event)
        }
        window.callback = callback
        onDispose {
            activity.turnKey = null
            if (window.callback === callback) window.callback = original
            controller.show(WindowInsetsCompat.Type.systemBars())
            window.attributes = window.attributes.apply { screenBrightness = -1f }
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            view?.apply {
                stopLoading()
                removeJavascriptInterface("Siwu")
                destroy()
            }
        }
    }
    LaunchedEffect(engineConfig, loading) {
        if (!loading) command("config", engineConfig)
    }
    LaunchedEffect(live, panel) {
        val light = live.getInt("light")
        window.attributes = window.attributes.apply {
            screenBrightness = if (light < 0) -1f else light.coerceAtLeast(2) / 100f
        }
        activity.turnKey = if (live.getBoolean("keys") && panel == "") ({ forward -> command("turn", forward) }) else null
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

    val paper = if (ink) Color.White else readingPaper(tone)
    BoxWithConstraints(Modifier.fillMaxSize().background(paper)) {
        val boxWidth = maxWidth
        val boxHeight = maxHeight
        val sheetWidth = Modifier.align(Alignment.BottomCenter).then(if (boxWidth > 640.dp) Modifier.width(640.dp) else Modifier.fillMaxWidth())
        AndroidView(
            factory = { ctx -> engine(ctx, db.file(b), ::handle).also { view = it } },
            modifier = Modifier.fillMaxSize()
                .then(if (showStatus) Modifier.statusBarsPadding() else Modifier)
                .then(if (showNav) Modifier.navigationBarsPadding() else Modifier)
        )
        if (loading) Text("正在排版…", Modifier.align(Alignment.Center))

        if (panel == "" && !loading && error.isEmpty()) {
            if (live.getBoolean("footer")) {
                val footerColor = if (ink) Color.Black else if (darkTone) Color(0xFFB9B7B1) else Color(0xFF575751)
                Row(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .then(if (showNav) Modifier.navigationBarsPadding() else Modifier)
                        .padding(horizontal = 18.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        place.str("name"), Modifier.weight(1f), fontSize = 10.sp, lineHeight = 14.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, color = footerColor
                    )
                    if (live.getBoolean("pageInfo")) Text(
                        place.str("page") + "   " + ("%.1f%%".format(place.optDouble("percentage", 0.0))),
                        Modifier.padding(start = 8.dp), fontSize = 10.sp, lineHeight = 14.sp, color = footerColor
                    )
                }
            }
            selection?.let { mark ->
                val y = mark.optDouble("bottom", 0.5).toFloat().coerceIn(0f, 1f)
                val top = mark.optDouble("top", 0.5).toFloat().coerceIn(0f, 1f)
                val dy = if (y < .74f) boxHeight * y + 34.dp else boxHeight * top - 108.dp
                Button(
                    { changeMarks(marks.objects() + mark); selection = null },
                    Modifier.align(Alignment.TopCenter)
                        .offset(y = dy.coerceIn(0.dp, (boxHeight - 56.dp).coerceAtLeast(0.dp)))
                ) { Text("划线") }
            }
        }

        if (error != "") Surface(Modifier.align(Alignment.Center)) {
            Column(Modifier.padding(24.dp)) {
                Text(error)
                TextButton(exit) { Text("返回书库") }
            }
        }

        if (showTop) {
            Surface(
                Modifier.fillMaxWidth().align(Alignment.TopCenter)
                    .then(if (showStatus) Modifier.statusBarsPadding() else Modifier),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 1.dp,
                shadowElevation = 1.dp
            ) {
                Row(
                    Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton({ exit() }, Modifier.size(48.dp)) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, "退出阅读")
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                        Text(
                            place.str("name").ifBlank { b.title }, fontSize = 14.sp,
                            fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            b.title, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    val cfi = place.str("cfi")
                    val existing = marks.objects().find { it.str("href") == cfi && !it.optBoolean("highlight") }
                    IconButton({ toggleBookmark() }, Modifier.size(48.dp), enabled = cfi.isNotEmpty()) {
                        Icon(
                            if (existing == null) Icons.Outlined.BookmarkBorder else Icons.Filled.Bookmark,
                            if (existing == null) "添加书签" else "移除书签"
                        )
                    }
                }
            }
        }

        if (panel == "main") {
            ReaderSheet(sheetWidth.heightIn(max = boxHeight * .56f), bottomInset = showNav) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 44.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(place.str("page").ifBlank { "全书进度" }, Modifier.widthIn(min = 48.dp), fontSize = 12.sp, maxLines = 1)
                        Slider(
                            drag ?: place.optDouble("percentage", 0.0).toFloat(), { drag = it },
                            Modifier.weight(1f).padding(horizontal = 8.dp), valueRange = 0f..100f,
                            onValueChangeFinished = {
                                drag?.let { command("fraction", it / 100f) }
                                drag = null
                                closePanels()
                            }
                        )
                        Text(
                            "%.1f%%".format(drag ?: place.optDouble("percentage", 0.0).toFloat()),
                            Modifier.widthIn(min = 44.dp), fontSize = 12.sp, textAlign = androidx.compose.ui.text.style.TextAlign.End
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            { command("chapter", false); closePanels() },
                            Modifier.weight(1f).heightIn(min = 44.dp),
                            enabled = place.optBoolean("hasPrev", false)
                        ) {
                            Icon(Icons.Outlined.SkipPrevious, null, Modifier.size(20.dp))
                            Text("上一章", Modifier.padding(start = 4.dp))
                        }
                        VerticalDivider(Modifier.height(22.dp))
                        TextButton(
                            { command("chapter", true); closePanels() },
                            Modifier.weight(1f).heightIn(min = 44.dp),
                            enabled = place.optBoolean("hasNext", false)
                        ) {
                            Text("下一章", Modifier.padding(end = 4.dp))
                            Icon(Icons.Outlined.SkipNext, null, Modifier.size(20.dp))
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                        MainMenuEntry("目录", Icons.AutoMirrored.Outlined.MenuBook) { open("toc") }
                        MainMenuEntry(if (darkTone) "日间" else "夜间", if (darkTone) Icons.Outlined.LightMode else Icons.Outlined.DarkMode) { toggleNight() }
                        MainMenuEntry("阅读设置", Icons.Outlined.Tune) { open("settings") }
                        MainMenuEntry("搜索", Icons.Outlined.Search) { open("search") }
                    }
                }
            }
        }

        if (panel == "settings") {
            ReaderSheet(sheetWidth.heightIn(max = boxHeight * .62f), bottomInset = showNav) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    QuickReadingControls(
                        live,
                        onChange = { next -> update(settings(next)) },
                        onOpenTypography = {
                            advancedStart = "fonts"
                            open("advanced")
                        },
                        onOpenDisplay = {
                            advancedStart = "group:display"
                            open("advanced")
                        },
                        onOpenMore = {
                            advancedStart = "root"
                            open("advanced")
                        }
                    )
                }
            }
        }

        if (secondary) {
            ReaderSheet(
                sheetWidth.heightIn(max = boxHeight * .72f).then(if (panel == "search") Modifier.imePadding() else Modifier),
                bottomInset = showNav
            ) {
                if (panel == "search") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("搜索全书", Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                        TextButton({ open("bookmarks") }) { Text("书签") }
                        TextButton({ closePanels() }) { Text("关闭") }
                    }
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            query, { query = it }, Modifier.weight(1f), singleLine = true,
                            placeholder = { Text("输入关键词") }
                        )
                        TextButton(
                            { searching = true; command("search", query) },
                            enabled = query.isNotBlank() && !searching
                        ) { Text(if (searching) "查找中" else "查找") }
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        val tabs = listOf("目录", "书签", "划线")
                        val names = listOf("toc", "bookmarks", "highlights")
                        Box(Modifier.weight(1f)) {
                            Choices(tabs, names.indexOf(panel)) { panel = names[it] }
                        }
                        IconButton({ open("search") }, Modifier.size(48.dp)) {
                            Icon(Icons.Outlined.Search, "搜索全书")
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
                val listHeight = (boxHeight * .40f).coerceAtLeast(112.dp).coerceAtMost(340.dp)
                key(panel) {
                    LazyColumn(
                        Modifier.fillMaxWidth().height(listHeight),
                        state = rememberLazyListState((current - 2).coerceAtLeast(0))
                    ) {
                        if (entries.isEmpty()) item {
                            Text(
                                when (panel) {
                                    "search" -> "暂无结果"
                                    "toc" -> "暂无目录"
                                    "bookmarks" -> "暂无书签"
                                    else -> "暂无划线"
                                },
                                Modifier.padding(18.dp)
                            )
                        }
                        itemsIndexed(entries) { index, item ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (index == current) Icon(
                                    Icons.AutoMirrored.Outlined.MenuBook, "当前章节", Modifier.size(20.dp),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    item.str("name"), Modifier.weight(1f).clickable {
                                        command("jump", item.str("href"))
                                        closePanels()
                                    }.padding(horizontal = 10.dp, vertical = 13.dp),
                                    fontWeight = if (index == current) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 3, overflow = TextOverflow.Ellipsis, fontSize = 15.sp
                                )
                                if (panel == "bookmarks" || panel == "highlights") IconButton(
                                    { removal = item }, Modifier.size(48.dp)
                                ) { Icon(Icons.Outlined.MoreHoriz, "管理记录") }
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

        removal?.let { target ->
            Surface(
                Modifier.fillMaxWidth().align(Alignment.BottomCenter)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant),
                color = MaterialTheme.colorScheme.surface, tonalElevation = 3.dp
            ) {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 8.dp).navigationBarsPadding(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(if (target.optBoolean("highlight")) "移除这条划线？" else "移除此书签？", Modifier.weight(1f))
                    TextButton({ removal = null }) { Text("取消") }
                    TextButton({ changeMarks(marks.objects().filterNot { it === target }); removal = null }) { Text("移除") }
                }
            }
        }
    }
}

@Composable
private fun ReaderSheet(
    modifier: Modifier,
    bottomInset: Boolean,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        shadowElevation = 6.dp
    ) {
        Column(
            Modifier.fillMaxWidth().then(if (bottomInset) Modifier.navigationBarsPadding() else Modifier)
                .padding(start = 14.dp, end = 14.dp, top = 7.dp, bottom = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                Modifier.width(34.dp).height(4.dp)
                    .background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(2.dp))
            )
            Spacer(Modifier.height(6.dp))
            Column(Modifier.fillMaxWidth(), content = content)
        }
    }
}

@Composable
private fun RowScope.MainMenuEntry(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Column(
        Modifier.weight(1f).heightIn(min = 58.dp).clickable(onClick = onClick).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
    ) {
        Icon(icon, null, Modifier.size(23.dp), tint = MaterialTheme.colorScheme.onSurface)
        Text(label, Modifier.padding(top = 3.dp), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
    }
}
