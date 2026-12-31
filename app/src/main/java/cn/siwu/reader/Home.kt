package cn.siwu.reader

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import org.json.JSONObject

private val inFlight = setOf("排队中", "下载中", "等待重试")
fun String.downloading() = this in inFlight
fun Book.hasHistory(p: Position) = p.time.isNotBlank() || p.cfi.isNotBlank() || p.percent > 0

fun libraryColumns(screenWidthDp: Float, uiSize: UiSize, fontScale: Float): Int {
    if (uiSize == UiSize.LARGE || fontScale >= 1.15f || screenWidthDp < 360f) return 2
    return when {
        screenWidthDp >= 840f -> 6
        screenWidthDp >= 720f -> 5
        screenWidthDp >= 600f -> 4
        else -> 3
    }
}

@Composable
fun Home(
    db: Store,
    books: List<Book>,
    groups: Map<String, List<Book>>,
    tick: Int,
    offline: Boolean,
    busy: Boolean,
    target: String?,
    columns: Int,
    modifier: Modifier,
    read: (Book) -> Unit,
    series: (String) -> Unit,
    retry: () -> Unit
) {
    val ink = LocalScreen.current.ink
    val colors = MaterialTheme.colorScheme
    val touch = LocalUiSize.current.touch
    val epub = remember(books) { books.filter { it.epub } }
    val available = remember(books, tick, offline) {
        if (offline) epub.filter { db.file(it).isFile } else epub
    }
    val opened = remember(tick) { db.get("opened") }
    val positions = remember(available, tick) { db.positions(available) }
    val hero = remember(available, positions, opened) {
        available.mapNotNull { book ->
            positions[book.key]?.takeIf { book.hasHistory(it) }?.let { book to it }
        }.maxByOrNull { it.second.time }?.first
            ?: available.firstOrNull { it.key == opened } ?: available.minWithOrNull(volumeOrder)
    }
    val newest = remember(books, hero, offline, tick) {
        books.filter { b ->
            b.epub && b != hero && (!offline || db.file(b).isFile)
        }.sortedByDescending { it.added }
    }
    val visibleGroups = remember(groups, tick, offline) {
        if (!offline) groups else groups.mapValues { (_, volumes) ->
            volumes.filter { db.file(it).isFile }
        }.filterValues { it.isNotEmpty() }
    }
    val homeState = rememberLazyListState()

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        state = homeState,
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item(key = "continue") {
            when {
                hero != null -> ContinueCard(db, hero, positions[hero.key] ?: hero.remote, target, ink, touch, read)
                busy && available.isEmpty() && books.isEmpty() -> Text(
                    "正在加载书库…", Modifier.padding(vertical = 28.dp),
                    fontSize = 15.sp, color = colors.onSurfaceVariant
                )
                offline && available.isEmpty() -> HomeEmptyState(
                    "离线，暂无已下载书籍", "重试", touch, retry
                )
                books.isEmpty() -> HomeEmptyState("书库为空", "重新加载", touch, retry)
                epub.isEmpty() -> HomeEmptyState("暂无 EPUB 书籍", "重新加载", touch, retry)
                else -> HomeEmptyState("暂无可用书籍", "重新加载", touch, retry)
            }
        }
        if (newest.isNotEmpty()) item(key = "recent") {
            Text(
                "最近入库", Modifier.padding(top = 24.dp, bottom = 12.dp),
                fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(columns) { index ->
                    val book = newest.getOrNull(index)
                    if (book == null) Spacer(Modifier.weight(1f))
                    else {
                        val state = db.status(book)
                        val status = when {
                            state.downloading() || state == "继续下载" || state == "重试" -> state
                            else -> null
                        }
                        Column(
                            Modifier.weight(1f).clickable(onClickLabel = "阅读") { read(book) }
                        ) {
                            Cover(db, book, ink)
                            Text(
                                book.title, Modifier.padding(top = 8.dp),
                                fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium,
                                maxLines = 2, overflow = TextOverflow.Ellipsis
                            )
                            if (status != null) Text(
                                status, Modifier.padding(top = 2.dp),
                                fontSize = 12.sp, color = colors.primary,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
        if (!db.standalone && visibleGroups.isNotEmpty()) {
            item(key = "series-header") {
                Row(
                    Modifier.fillMaxWidth().padding(top = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("系列", Modifier.weight(1f), fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold)
                    TextButton({ series("") }, Modifier.heightIn(min = touch)) { Text("查看全部", fontSize = 13.sp) }
                }
            }
            items(visibleGroups.entries.take(3), key = { "series:" + it.key }) { (title, volumes) ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = touch)
                        .clickable(onClickLabel = "查看系列") { series(title) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.width(40.dp)) { Cover(db, volumes.first(), ink) }
                    Text(
                        title, Modifier.weight(1f).padding(horizontal = 12.dp),
                        fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${volumes.size} 卷", fontSize = 13.sp, color = colors.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun ContinueCard(
    db: Store,
    hero: Book,
    p: Position,
    target: String?,
    ink: Boolean,
    touch: Dp,
    read: (Book) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val history = hero.hasHistory(p)
    val chapter = db.obj("anchor:" + hero.key).takeIf { it.str("cfi") == p.cfi }?.str("name").orEmpty()
    val state = db.status(hero)
    val action = when {
        target == hero.key -> if (state.downloading()) "正在下载 · 暂停" else "正在打开…"
        state == "已下载" -> if (history) "继续阅读" else "开始阅读"
        state == "重试" -> "重试下载"
        history -> "下载并续读"
        else -> "下载并阅读"
    }
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().background(colors.secondaryContainer, shape)
            .then(if (ink) Modifier.border(1.dp, Color.Black, shape) else Modifier)
            .clickable(onClickLabel = action) { read(hero) }
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.width(84.dp)) { Cover(db, hero, ink) }
        Column(
            Modifier.weight(1f).padding(start = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                hero.title, fontSize = 18.sp, lineHeight = 24.sp,
                fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val subtitle = if (history) chapter.ifBlank { hero.authors.joinToString().ifBlank { hero.series } }
                    else hero.authors.joinToString().ifBlank { hero.series }
                Text(
                    subtitle, Modifier.weight(1f), fontSize = 13.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, color = colors.onSecondaryContainer
                )
                if (history) Text(
                    "%.1f%%".format(p.percent), Modifier.padding(start = 8.dp),
                    fontSize = 13.sp, fontWeight = FontWeight.Medium, color = colors.onSecondaryContainer,
                    maxLines = 1
                )
            }
            if (history) Box(
                Modifier.fillMaxWidth().height(4.dp)
                    .background(if (ink) Color.White else colors.outlineVariant, RoundedCornerShape(2.dp))
            ) {
                Box(
                    Modifier.fillMaxWidth((p.percent / 100.0).toFloat().coerceIn(0f, 1f))
                        .fillMaxHeight().background(colors.primary)
                )
            }
            Row(
                Modifier.padding(top = 2.dp).background(colors.primary, RoundedCornerShape(24.dp))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(action, color = colors.onPrimary, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, Modifier.size(22.dp), tint = colors.onPrimary)
            }
        }
    }
}

@Composable
private fun HomeEmptyState(title: String, action: String, touch: Dp, retry: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(title, fontSize = 16.sp, lineHeight = 24.sp)
        CompactAction(action, Icons.Outlined.Refresh, retry, Modifier.heightIn(min = touch))
    }
}
