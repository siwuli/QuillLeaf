package cn.siwu.reader

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

const val MAX_FONT_BYTES = 40L * 1024 * 1024
private val HEX = Regex("^[a-f0-9]{16}$")

fun fontFormat(head: ByteArray): String? {
    if (head.size < 4) return null
    val b = head.take(4).map { it.toInt() and 0xff }
    return when {
        b == listOf(0x00, 0x01, 0x00, 0x00) || b == listOf(0x74, 0x72, 0x75, 0x65) || b == listOf(0x74, 0x79, 0x70, 0x31) -> "ttf"
        b == listOf(0x4f, 0x54, 0x54, 0x4f) -> "otf"
        b == listOf(0x74, 0x74, 0x63, 0x66) -> "ttc"
        else -> null
    }
}

fun fontIdFor(sha256: String): String = sha256.lowercase().take(16)

fun safeFontDisplayName(raw: String): String {
    val base = raw.trim().substringAfterLast('/').substringAfterLast('\\')
        .replace(Regex("(?i)\\.(ttf|otf|ttc)$"), "")
    val clean = buildString {
        for (c in base) {
            if (c.code < 32 || c in "\\/:*?\"<>|") append('_') else append(c)
        }
    }.trim(' ', '.').take(64)
    return clean.ifBlank { "导入字体" }
}

/** The WebView only gets the exact app-private font path registered for this id. */
fun fontAssetAllowed(path: String, meta: FontMeta?): Boolean =
    meta != null && HEX.matches(meta.id) && path == "fonts/${meta.file}"

data class FontMeta(
    val id: String,
    val name: String,
    val file: String,
    val format: String,
    val bytes: Long,
    val sha256: String,
    val origin: String = "import",
    val sourceUrl: String = ""
) {
    fun json() = JSONObject().put("id", id).put("name", name).put("file", file).put("format", format)
        .put("bytes", bytes).put("sha256", sha256).put("origin", origin).put("sourceUrl", sourceUrl)
    companion object {
        fun parse(j: JSONObject) = FontMeta(
            j.optString("id"), j.optString("name"), j.optString("file"), j.optString("format"),
            j.optLong("bytes"), j.optString("sha256"), j.optString("origin", "import"), j.optString("sourceUrl")
        )
    }
}

data class RemoteFont(
    val key: String,
    val name: String,
    val vendor: String,
    val license: String,
    val sourceUrl: String,
    val downloadUrl: String?,
    val expectedBytes: Long?,
    val expectedSha256: String?,
    val hint: String
)

/**
 * Verified against the official GitHub release APIs on 2026-12-31.
 * LXGW WenKai v1.530 exposes a single TTF. Source Han releases ship large ZIPs, so the app
 * deliberately opens the official release page instead of pretending to download/import a ZIP.
 */
val OFFICIAL_FONTS = listOf(
    RemoteFont(
        "lxgw-wenkai", "霞鹜文楷 Regular", "lxgw/LxgwWenKai", "OFL-1.1",
        "https://github.com/lxgw/LxgwWenKai/releases/tag/v1.530",
        "https://github.com/lxgw/LxgwWenKai/releases/download/v1.530/LXGWWenKai-Regular.ttf",
        25_928_940L, "2d73eea94ad808999d90c0000c239a84a33b09d4bc6ab6c5b8bbf1eda8a7fc8b",
        "约 24.7 MB · 可直接下载"
    ),
    RemoteFont(
        "source-han-serif", "思源宋体", "adobe-fonts/source-han-serif", "OFL-1.1",
        "https://github.com/adobe-fonts/source-han-serif/releases/tag/2.003R",
        null, null, null, "官方发布页 · 简体中文 ZIP 约 66–132 MB，解压后导入 OTF"
    ),
    RemoteFont(
        "source-han-sans", "思源黑体", "adobe-fonts/source-han-sans", "OFL-1.1",
        "https://github.com/adobe-fonts/source-han-sans/releases/tag/2.005R",
        null, null, null, "官方发布页 · 简体中文 ZIP 约 51–95 MB，解压后导入 OTF"
    )
)

const val FONT_PREVIEW_TEXT = "山川异域，风月同天  Aa 123"

sealed interface FontPreviewState {
    data object Loading : FontPreviewState
    data class Ready(val family: FontFamily) : FontPreviewState
    data object Unavailable : FontPreviewState
}

fun officialFontInstalled(remote: RemoteFont, installed: List<FontMeta>): FontMeta? =
    installed.firstOrNull {
        it.origin == "download:${remote.key}" ||
            (remote.expectedSha256 != null && it.sha256.equals(remote.expectedSha256, ignoreCase = true))
    }

class FontImportException(message: String) : Exception(message)

class FontStore(val ctx: Context) {
    val dir = File(ctx.filesDir, "fonts").apply { mkdirs() }
    private val prefs = ctx.getSharedPreferences("fonts", Context.MODE_PRIVATE)

    fun list(): List<FontMeta> = runCatching {
        val array = JSONArray(prefs.getString("items", "[]") ?: "[]")
        (0 until array.length()).mapNotNull { i -> array.optJSONObject(i)?.let(FontMeta::parse) }
            .filter { HEX.matches(it.id) && it.file == "${it.id}.${it.format}" && File(dir, it.file).isFile }
    }.getOrDefault(emptyList())

    fun get(id: String): FontMeta? = if (!HEX.matches(id)) null else list().firstOrNull { it.id == id }

    fun resolve(id: String): FontMeta? = get(id)?.takeIf { File(dir, it.file).isFile }

    fun file(meta: FontMeta) = File(dir, meta.file)

    private fun save(items: List<FontMeta>) {
        val array = JSONArray()
        items.forEach { array.put(it.json()) }
        prefs.edit().putString("items", array.toString()).commit()
    }

    fun import(uri: Uri): FontMeta {
        val resolver = ctx.contentResolver
        val label = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull().orEmpty().ifBlank { "导入字体" }
        val temp = File.createTempFile("font-import-", ".part", dir)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            requireNotNull(resolver.openInputStream(uri)) { "无法读取字体文件" }.use { input ->
                temp.outputStream().use { out ->
                    val buffer = ByteArray(65536)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_FONT_BYTES) throw FontImportException("字体文件超过 40 MB")
                        if (total <= MAX_FONT_BYTES) digest.update(buffer, 0, count)
                        out.write(buffer, 0, count)
                    }
                }
            }
            if (total <= 0L) throw FontImportException("字体文件为空")
            return storeFile(temp, safeFontDisplayName(label), "import", "", digest.digest().hex())
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    fun importDownloaded(temp: File, displayName: String, key: String, sourceUrl: String): FontMeta {
        if (!temp.isFile || temp.length() <= 0L) throw FontImportException("下载的字体文件为空")
        if (temp.length() > MAX_FONT_BYTES) throw FontImportException("字体文件超过 40 MB")
        val digest = MessageDigest.getInstance("SHA-256")
        temp.inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return storeFile(temp, safeFontDisplayName(displayName), "download:$key", sourceUrl, digest.digest().hex())
    }

    private fun storeFile(temp: File, name: String, origin: String, sourceUrl: String, sha256: String): FontMeta {
        val head = ByteArray(4)
        val read = temp.inputStream().use { it.read(head) }
        val format = fontFormat(head.copyOf(read.coerceAtLeast(0)))
            ?: throw FontImportException("不是有效的 TTF 或 OTF 字体")
        if (format == "ttc") throw FontImportException("暂不支持 TTC 字体集，请导入 TTF 或 OTF")
        val id = fontIdFor(sha256)
        val existing = list().firstOrNull { it.id == id || it.sha256 == sha256 }
        if (existing != null) throw FontImportException("已导入过相同字体：${existing.name}")
        runCatching { Typeface.createFromFile(temp) }.getOrNull()
            ?: throw FontImportException("无法解析字体文件")
        val finalFile = File(dir, "$id.$format")
        if (finalFile.exists()) finalFile.delete()
        if (!temp.renameTo(finalFile)) {
            temp.copyTo(finalFile, overwrite = true)
            temp.delete()
        }
        val meta = FontMeta(id, name, "$id.$format", format, finalFile.length(), sha256, origin, sourceUrl)
        save(listOf(meta) + list().filterNot { it.id == id })
        return meta
    }

    fun delete(id: String): Boolean {
        val meta = list().firstOrNull { it.id == id } ?: return false
        save(list().filterNot { it.id == id })
        return File(dir, meta.file).delete()
    }
}

private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

data class DownloadedFont(val file: File, val sha256: String, val bytes: Long)

class FontDownloader {
    @Volatile private var connection: HttpURLConnection? = null
    @Volatile private var cancelled = false

    fun cancel() {
        cancelled = true
        runCatching { connection?.disconnect() }
    }

    fun download(url: String, dest: File, onProgress: (Long, Long) -> Unit): DownloadedFont {
        cancelled = false
        var current: HttpURLConnection? = null
        try {
            var target = URL(url)
            var redirects = 0
            while (true) {
                val conn = target.openConnection() as HttpURLConnection
                current = conn
                connection = conn
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("User-Agent", "SIWUReader/0.3")
                conn.setRequestProperty("Accept", "application/octet-stream")
                val code = conn.responseCode
                if (code in 300..399) {
                    val location = conn.getHeaderField("Location") ?: throw IOException("下载跳转无效")
                    conn.disconnect()
                    if (++redirects > 5) throw IOException("下载跳转次数过多")
                    target = URL(target, location)
                    continue
                }
                if (code !in 200..299) throw IOException("下载失败（$code）")
                val total = conn.contentLengthLong
                if (total > MAX_FONT_BYTES) throw IOException("字体文件超过 40 MB")
                val digest = MessageDigest.getInstance("SHA-256")
                var done = 0L
                var lastPost = 0L
                conn.inputStream.use { input ->
                    dest.outputStream().use { out ->
                        val buffer = ByteArray(65536)
                        while (true) {
                            if (cancelled) throw CancellationException("已取消下载")
                            val count = input.read(buffer)
                            if (count < 0) break
                            done += count
                            if (done > MAX_FONT_BYTES) throw IOException("字体文件超过 40 MB")
                            out.write(buffer, 0, count)
                            digest.update(buffer, 0, count)
                            if (done - lastPost >= 131_072 || done == total) {
                                lastPost = done
                                onProgress(done, total)
                            }
                        }
                        out.fd.sync()
                    }
                }
                if (cancelled) throw CancellationException("已取消下载")
                if (total > 0 && done != total) throw IOException("下载不完整，请重试")
                onProgress(done, total)
                return DownloadedFont(dest, digest.digest().hex(), done)
            }
        } finally {
            connection = null
            current?.disconnect()
        }
    }
}

fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
    bytes >= 1024L -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}

fun builtInFontName(index: Int): String = ReaderFace.at(index).label

fun fontLabel(config: JSONObject, store: FontStore): String {
    val id = config.str("fontId")
    if (id.isNotBlank()) {
        val meta = store.resolve(id)
        if (meta != null) return meta.name
        return builtInFontName(config.optInt("font", 0)) + "（回退）"
    }
    return builtInFontName(config.optInt("font", 0))
}

@Composable
fun CompactFontPicker(config: JSONObject, onChange: (JSONObject) -> Unit) {
    val context = LocalContext.current
    val store = remember { FontStore(context) }
    val bundled by produceState<Map<ReaderFace, FontPreviewState>>(emptyMap(), context.assets) {
        value = withContext(Dispatchers.IO) {
            ReaderFace.entries.filter { it.asset != null }.associateWith { face ->
                runCatching { FontFamily(Typeface.createFromAsset(context.assets, requireNotNull(face.asset))) }
                    .fold({ FontPreviewState.Ready(it) }, { FontPreviewState.Unavailable })
            }
        }
    }
    val customFonts = remember { store.list() }
    val previews by produceState<Map<String, FontPreviewState>>(
        initialValue = emptyMap(),
        customFonts.map { Triple(it.id, it.sha256, store.file(it).lastModified()) }
    ) {
        value = customFonts.associate { it.id to FontPreviewState.Loading }
        value = withContext(Dispatchers.IO) {
            customFonts.associate { meta ->
                val preview = runCatching { FontFamily(Typeface.createFromFile(store.file(meta))) }
                    .fold({ FontPreviewState.Ready(it) }, { FontPreviewState.Unavailable })
                meta.id to preview
            }
        }
    }
    val selectedId = config.str("fontId")
    val touch = LocalUiSize.current.touch
    fun apply(next: JSONObject) = onChange(settings(next))
    fun chooseBuiltIn(index: Int) = apply(JSONObject(config.toString()).put("font", index).put("fontId", ""))
    fun chooseCustom(meta: FontMeta) = apply(JSONObject(config.toString()).put("fontId", meta.id))

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsSectionLabel("选择字体")
        SettingsCard {
            ReaderFace.entries.forEachIndexed { index, face ->
                val selected = selectedId.isBlank() && config.optInt("font", 0) == face.slot
                val sample = when (face) {
                    ReaderFace.ORIGINAL -> null
                    ReaderFace.MONO -> "Aa Bb  0123456789  iIlW"
                    else -> FONT_PREVIEW_TEXT
                }
                val preview = when (face) {
                    ReaderFace.MONO -> FontPreviewState.Ready(FontFamily.Monospace)
                    else -> bundled[face] ?: FontPreviewState.Loading
                }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = if (sample == null) touch else touch + 12.dp)
                        .selectable(selected = selected, role = Role.RadioButton) { chooseBuiltIn(face.slot) }
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(face.label, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        if (sample != null) when (preview) {
                            is FontPreviewState.Ready -> Text(
                                sample, fontFamily = preview.family, fontSize = 17.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            FontPreviewState.Loading -> Text(
                                "加载中…", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            FontPreviewState.Unavailable -> Text(
                                "字体加载失败", fontSize = 13.sp, color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    if (selected) Icon(
                        Icons.Outlined.CheckCircle, "已选字体", Modifier.size(22.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                if (index < ReaderFace.entries.lastIndex) SettingDivider()
            }
        }
        if (customFonts.isNotEmpty()) {
            SettingsCard {
                customFonts.forEachIndexed { index, meta ->
                    val selected = selectedId == meta.id
                    val preview = previews[meta.id] ?: FontPreviewState.Loading
                    val family = (preview as? FontPreviewState.Ready)?.family
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = touch + 12.dp)
                            .selectable(selected = selected, role = Role.RadioButton) { chooseCustom(meta) }
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                meta.name, fontSize = 15.sp, fontWeight = FontWeight.Medium, fontFamily = family,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            when (preview) {
                                is FontPreviewState.Ready -> Text(
                                    FONT_PREVIEW_TEXT, fontSize = 16.sp, fontFamily = family,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                FontPreviewState.Loading -> Text(
                                    "加载中…", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                FontPreviewState.Unavailable -> Text(
                                    "无法预览", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (selected) Icon(
                            Icons.Outlined.CheckCircle, "已选字体", Modifier.size(22.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (index < customFonts.lastIndex) SettingDivider()
                }
            }
        }
    }
}

@Composable
fun FontsPage(
    config: JSONObject,
    onChange: (JSONObject) -> Unit,
    padding: PaddingValues = PaddingValues(0.dp)
) {
    val context = LocalContext.current
    val store = remember { FontStore(context) }
    val touch = LocalUiSize.current.touch
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val handler = remember { Handler(Looper.getMainLooper()) }
    var version by remember { mutableStateOf(0) }
    val bundled by produceState<Map<ReaderFace, FontPreviewState>>(emptyMap(), context.assets) {
        value = withContext(Dispatchers.IO) {
            ReaderFace.entries.filter { it.asset != null }.associateWith { face ->
                runCatching { FontFamily(Typeface.createFromAsset(context.assets, requireNotNull(face.asset))) }
                    .fold({ FontPreviewState.Ready(it) }, { FontPreviewState.Unavailable })
            }
        }
    }
    val customFonts = remember(version) { store.list() }
    val fontPreviews by produceState<Map<String, FontPreviewState>>(
        initialValue = emptyMap(),
        customFonts.map { Triple(it.id, it.sha256, store.file(it).lastModified()) }
    ) {
        value = customFonts.associate { it.id to FontPreviewState.Loading }
        value = withContext(Dispatchers.IO) {
            customFonts.associate { meta ->
                val preview = runCatching { FontFamily(Typeface.createFromFile(store.file(meta))) }
                    .fold(
                        onSuccess = { FontPreviewState.Ready(it) },
                        onFailure = { FontPreviewState.Unavailable }
                    )
                meta.id to preview
            }
        }
    }
    fun previewOf(meta: FontMeta): FontPreviewState =
        fontPreviews[meta.id] ?: FontPreviewState.Loading
    var message by remember { mutableStateOf("") }
    var importing by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<FontMeta?>(null) }
    var downloader by remember { mutableStateOf<FontDownloader?>(null) }
    var downloadJob by remember { mutableStateOf<Job?>(null) }
    var busyKey by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf(0f) }
    var received by remember { mutableStateOf(0L) }
    var total by remember { mutableStateOf(-1L) }
    var failedKey by remember { mutableStateOf<String?>(null) }

    fun apply(next: JSONObject) = onChange(settings(next))
    fun chooseBuiltIn(index: Int) = apply(JSONObject(config.toString()).put("font", index).put("fontId", ""))
    fun chooseCustom(meta: FontMeta) = apply(JSONObject(config.toString()).put("fontId", meta.id))

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            importing = true
            message = ""
            try {
                val meta = withContext(Dispatchers.IO) { store.import(uri) }
                version++
                message = "已导入：${meta.name}"
            } catch (e: Exception) {
                message = e.message ?: "无法导入字体"
            } finally {
                importing = false
            }
        }
    }

    fun cancelDownload() {
        downloader?.cancel()
        downloadJob?.cancel()
        downloader = null
        downloadJob = null
        busyKey = null
        failedKey = null
        progress = 0f
        message = "已取消下载"
        runCatching { File(store.dir, "download-lxgw-wenkai.part").delete() }
    }

    fun startDownload(remote: RemoteFont) {
        val url = remote.downloadUrl ?: return
        downloader?.cancel()
        downloadJob?.cancel()
        val jobDownloader = FontDownloader()
        val temp = File(store.dir, "download-${remote.key}.part")
        downloader = jobDownloader
        busyKey = remote.key
        failedKey = null
        progress = 0f
        received = 0L
        total = remote.expectedBytes ?: -1L
        message = ""
        downloadJob = scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    jobDownloader.download(url, temp) { done, length ->
                        handler.post {
                            if (downloader === jobDownloader) {
                                received = done
                                if (length > 0) total = length
                                progress = if (length > 0) (done.toFloat() / length).coerceIn(0f, 1f) else 0f
                            }
                        }
                    }
                }
                if (remote.expectedSha256 != null && !result.sha256.equals(remote.expectedSha256, ignoreCase = true))
                    throw IOException("字体校验失败，请重试")
                val existing = withContext(Dispatchers.IO) {
                    store.list().firstOrNull { it.sha256.equals(result.sha256, ignoreCase = true) }
                }
                if (existing != null) {
                    version++
                    if (downloader === jobDownloader) message = "已存在相同字体：${existing.name}"
                } else {
                    val meta = withContext(Dispatchers.IO) {
                        store.importDownloaded(temp, remote.name, remote.key, remote.sourceUrl)
                    }
                    version++
                    if (downloader === jobDownloader) message = "已下载：${meta.name}，可离线使用"
                }
            } catch (e: CancellationException) {
                if (downloader === jobDownloader) message = "已取消下载"
            } catch (e: FontImportException) {
                version++
                if (downloader === jobDownloader) {
                    failedKey = null
                    message = e.message ?: "无法保存字体"
                }
            } catch (e: Exception) {
                if (downloader === jobDownloader) {
                    failedKey = remote.key
                    message = "下载失败：${e.message?.take(80) ?: "请检查网络"}"
                }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { if (temp.exists()) temp.delete() }
                handler.post {
                    if (downloader === jobDownloader) {
                        busyKey = null
                        downloader = null
                        downloadJob = null
                    }
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            downloader?.cancel()
            downloadJob?.cancel()
        }
    }

    val selectedId = config.str("fontId")
    Column(
        Modifier.fillMaxWidth().padding(padding),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val selectedMeta = if (selectedId.isNotBlank()) store.resolve(selectedId) else null
        if (selectedId.isNotBlank() && selectedMeta == null) {
            SettingsCard {
                SettingRow(
                    "所选字体在本机不可用", "已回退到${builtInFontName(config.optInt("font", 0))}",
                    onClick = { chooseBuiltIn(config.optInt("font", 0)) }
                )
            }
        }
        SettingsSectionLabel("阅读字体")
        SettingsCard {
            ReaderFace.entries.forEach { face ->
                val selected = selectedId.isBlank() && config.optInt("font", 0) == face.slot
                val sample = when (face) {
                    ReaderFace.ORIGINAL -> null
                    ReaderFace.MONO -> "Aa Bb  0123456789  iIlW"
                    else -> FONT_PREVIEW_TEXT
                }
                val preview = when (face) {
                    ReaderFace.MONO -> FontPreviewState.Ready(FontFamily.Monospace)
                    else -> bundled[face] ?: FontPreviewState.Loading
                }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = if (sample == null) touch else touch + 20.dp)
                        .selectable(selected = selected, role = Role.RadioButton) { chooseBuiltIn(face.slot) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(face.label, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        if (sample != null) when (preview) {
                            is FontPreviewState.Ready -> Text(
                                sample, fontFamily = preview.family, fontSize = 18.sp,
                                fontWeight = FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            FontPreviewState.Loading -> Text("加载中…", fontSize = 13.sp)
                            FontPreviewState.Unavailable -> Text("字体加载失败", color = MaterialTheme.colorScheme.error)
                        }
                    }
                    RadioButton(selected = selected, onClick = null)
                }
                if (face != ReaderFace.MONO) SettingDivider()
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            SettingsSectionLabel("本机字体")
            Spacer(Modifier.weight(1f))
            CompactAction(
                if (importing) "导入中…" else "导入字体文件", Icons.Outlined.FileOpen,
                // Android file providers label TTF/OTF inconsistently; open all files and validate
                // the byte signature inside the app instead of relying on a MIME label.
                onClick = { if (!importing) picker.launch(arrayOf("*/*")) },
                enabled = !importing
            )
        }
        Text("TTF / OTF，最大 40 MB；仅保存到本应用", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (customFonts.isEmpty()) {
            SettingsCard { InfoRow("尚未导入字体", "可从下方官方来源获取") }
        } else {
            SettingsCard {
                customFonts.forEachIndexed { index, meta ->
                    val selected = selectedId == meta.id
                    val preview = previewOf(meta)
                    val family = (preview as? FontPreviewState.Ready)?.family
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = selected, role = Role.RadioButton) { chooseCustom(meta) }
                            .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    meta.name, fontSize = 16.sp, fontWeight = FontWeight.Medium, fontFamily = family,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                                )
                                if (selected) Icon(Icons.Outlined.CheckCircle, "使用中", Modifier.padding(start = 4.dp).size(20.dp), tint = MaterialTheme.colorScheme.primary)
                            }
                            Text(
                                "${meta.format.uppercase()} · ${formatBytes(meta.bytes)} · ${if (meta.origin.startsWith("download:")) "官方下载" else "本机导入"}",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            when (preview) {
                                is FontPreviewState.Ready -> Text(
                                    FONT_PREVIEW_TEXT, fontSize = 15.sp, fontFamily = preview.family,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                FontPreviewState.Loading -> Text(
                                    "预览加载中…", fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                FontPreviewState.Unavailable -> Text(
                                    "无法预览，请重新导入", fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        IconButton(onClick = { pendingDelete = meta }, modifier = Modifier.size(touch)) {
                            Icon(Icons.Outlined.Delete, "删除 ${meta.name}", Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (index < customFonts.lastIndex) SettingDivider()
                }
            }
        }

        SettingsSectionLabel("免费开源字体")
        Text("仅在你点击后联网下载；字体文件不会上传到 WebDAV", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OFFICIAL_FONTS.forEach { remote ->
            val installed = officialFontInstalled(remote, customFonts)
            val preview = installed?.let(::previewOf)
            val family = (preview as? FontPreviewState.Ready)?.family
            SettingsCard {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                remote.name, fontSize = 16.sp, fontWeight = FontWeight.Medium, fontFamily = family,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            if (preview != null) when (preview) {
                                is FontPreviewState.Ready -> Text(
                                    FONT_PREVIEW_TEXT, fontSize = 15.sp, fontFamily = preview.family,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                FontPreviewState.Loading -> Text(
                                    "预览加载中…", fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                FontPreviewState.Unavailable -> Text(
                                    "无法预览", fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (installed != null) {
                            if (selectedId == installed.id) Text("使用中", fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
                            else CompactAction("应用", Icons.Outlined.CheckCircle, { chooseCustom(installed) })
                        } else Text("未安装", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("${remote.license} · ${remote.vendor}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(remote.hint, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (remote.downloadUrl != null) {
                        if (busyKey == remote.key) {
                            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    if (total > 0) "${formatBytes(received)} / ${formatBytes(total)}" else "已接收 ${formatBytes(received)}",
                                    Modifier.weight(1f), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                TextButton(onClick = { cancelDownload() }) { Text("取消下载") }
                            }
                        } else if (installed == null) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                CompactAction(
                                    if (failedKey == remote.key) "重试" else "下载",
                                    Icons.Outlined.Download, { startDownload(remote) }, container = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary
                                )
                                CompactAction("官方页面", Icons.Outlined.OpenInNew, { uriHandler.openUri(remote.sourceUrl) })
                            }
                        }
                    } else {
                        CompactAction("打开官方发布页", Icons.Outlined.OpenInNew, { uriHandler.openUri(remote.sourceUrl) })
                    }
                }
            }
        }
        if (message.isNotBlank()) Text(message, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(6.dp))
    }

    pendingDelete?.let { target ->
        val inUse = selectedId == target.id
        ConfirmDialog(
            title = "删除字体？",
            text = if (inUse) "正在使用「${target.name}」，删除后将安全回退到系统字体，不会影响书籍和阅读进度。"
                else "将从本机删除「${target.name}」，不会影响书籍和阅读进度。",
            confirmLabel = "删除",
            onDismiss = { pendingDelete = null },
            onConfirm = {
                if (inUse) chooseBuiltIn(config.optInt("font", 0))
                val removed = store.delete(target.id)
                version++
                message = if (removed) "已删除：${target.name}" else "字体文件已不存在"
                pendingDelete = null
            }
        )
    }
}
