package com.codezyu.library

import android.graphics.BitmapFactory
import android.text.Html
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import java.net.URL
import kotlinx.coroutines.*
import org.json.*

class SearchState {
    var q by mutableStateOf("")
    var exact by mutableStateOf(false)
    var format by mutableIntStateOf(0)
    var sort by mutableIntStateOf(0)
    var lang by mutableStateOf("")
    var from by mutableStateOf("")
    var to by mutableStateOf("")
    var mode by mutableIntStateOf(0)
    var grid by mutableStateOf(false)
    var filters by mutableStateOf(false)
    var results by mutableStateOf(listOf<RemoteBook>())
    var versions by mutableStateOf(listOf<RemoteBook>())
    var selected by mutableStateOf<RemoteBook?>(null)
    var message by mutableStateOf("")
    var loading by mutableStateOf(false)
    var host by mutableStateOf("")
    var page by mutableIntStateOf(1)
    var more by mutableStateOf(false)

    fun fields(p: Int) = buildMap {
        put("message", q.trim())
        put("page", p.toString())
        put("limit", "50")
        if (exact) put("e", "1")
        if (format != 0) put("extensions[]", if (format == 1) "epub" else "pdf")
        if (lang.isNotBlank()) put("languages[]", lang.trim().lowercase())
        if (from.isNotBlank()) put("yearFrom", from)
        if (to.isNotBlank()) put("yearTo", to)
    }

    suspend fun load(app: LibraryApp, next: Boolean = false) {
        if (loading || mode == 0 && q.isBlank()) return
        loading = true
        message = ""
        if (!next) {
            results = emptyList()
            selected = null
            page = 1
            more = false
            host = app.host()
        }
        val target = if (next) page + 1 else 1
        val path =
            when (mode) {
                1 -> "user/book/saved?page=$target&limit=50"
                2 -> "user/book/downloaded?page=$target&limit=50"
                else -> "book/search"
            }
        val params = if (mode == 0) fields(target) else null
        if (mode == 0)
            app.put(
                "searches",
                (listOf(q.trim()) + app.get("searches").lines())
                    .distinct()
                    .take(15)
                    .joinToString("\n"),
            )
        try {
            val data = withContext(Dispatchers.IO) { eapi(host, path, app.account(host), params) }
            results = (results + data.remoteList()).distinctBy { it.ref }
            page = target
            more = (data.optJSONObject("pagination")?.optInt("total_pages") ?: 0) > page
            if (results.isEmpty()) message = "没有找到匹配的图书"
        } catch (e: Exception) {
            message = e.message ?: "查询失败"
        } finally {
            loading = false
        }
    }
}

@Composable
private fun RemoteCover(b: RemoteBook, w: Int) {
    val url = b.field("cover")
    val image by
        produceState<android.graphics.Bitmap?>(null, url) {
            if (url.startsWith("https://"))
                value =
                    withContext(Dispatchers.IO) {
                        runCatching {
                                URL(url)
                                    .openConnection()
                                    .apply {
                                        connectTimeout = 6500
                                        readTimeout = 9000
                                    }
                                    .getInputStream()
                                    .use {
                                        BitmapFactory.decodeStream(
                                            it,
                                            null,
                                            BitmapFactory.Options().apply { inSampleSize = 2 },
                                        )
                                    }
                            }
                            .getOrNull()
                    }
        }
    Box(
        Modifier.width(w.dp).aspectRatio(.69f).clip(RoundedCornerShape(3.dp)).background(Buff),
        contentAlignment = Alignment.Center,
    ) {
        if (image != null)
            Image(
                image!!.asImageBitmap(),
                null,
                Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        else Icon(Icons.Outlined.MenuBook, null, tint = Muted)
    }
}

@Composable
fun SearchPage() {
    val app = Ctx.current
    val nav = Nav.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val s = remember { nav.search }
    fun submit(next: Boolean = false) {
        keyboard?.hide()
        s.filters = false
        scope.launch { s.load(app, next) }
    }
    BackHandler(s.selected != null || s.filters) {
        if (s.selected != null) s.selected = null else s.filters = false
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 760.dp
        Row(Modifier.fillMaxSize()) {
            if (wide || s.selected == null)
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Heading("找书") {
                        Action(Icons.Outlined.Tune, "搜索条件") { s.filters = !s.filters }
                        Action(
                            if (s.grid) Icons.Outlined.ViewList else Icons.Outlined.GridView,
                            "列表或网格",
                        ) {
                            s.grid = !s.grid
                        }
                        Action(Icons.Outlined.Download, "下载管理") { nav.preferences = "下载管理" }
                    }
                    Row(Modifier.padding(horizontal = 16.dp)) {
                        Choices(listOf("搜索", "云端收藏", "下载记录"), s.mode) {
                            if (!s.loading) {
                                s.mode = it
                                s.results = emptyList()
                                s.message = ""
                                s.selected = null
                                s.more = false
                                if (it != 0) submit()
                            }
                        }
                    }
                    if (s.mode == 0) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(end = 8.dp),
                        ) {
                            Box(Modifier.weight(1f)) {
                                InlineSearch(s.q, "书名、作者、ISBN、出版社", { s.q = it }) { submit() }
                            }
                            TextButton({ submit() }, enabled = !s.loading) { Text("搜索") }
                        }
                    }
                    if (s.filters && s.mode == 0)
                        Column(
                            Modifier.padding(horizontal = 18.dp)
                                .heightIn(max = 330.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            Choices(listOf("全部格式", "EPUB", "PDF"), s.format) { s.format = it }
                            Choices(listOf("相关性", "年份降序", "文件从小到大"), s.sort) { s.sort = it }
                            Field("语言，如 chinese、english", s.lang) { s.lang = it }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(Modifier.weight(1f)) { Field("起始年份", s.from) { s.from = it } }
                                Box(Modifier.weight(1f)) { Field("结束年份", s.to) { s.to = it } }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(s.exact, { s.exact = it })
                                Text("精确匹配", Modifier.weight(1f))
                                TextButton({ submit() }) { Text("应用筛选") }
                            }
                        }
                    if (s.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (s.message.isNotBlank())
                        Text(s.message, Modifier.padding(16.dp), color = Red)
                    if (s.results.isEmpty() && !s.loading) {
                        Column(
                            Modifier.padding(horizontal = 18.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            TextButton({ nav.preferences = "账号与域名" }) {
                                Text("${app.host()} · " + (app.account()?.name ?: "登录或切换域名"))
                            }
                            if (s.mode == 0 && app.get("searches").isNotBlank()) {
                                Text(
                                    "搜索历史",
                                    color = Muted,
                                    modifier = Modifier.padding(vertical = 12.dp),
                                )
                                for (item in
                                    app.get("searches").lines().filter(String::isNotBlank)) Text(
                                    item,
                                    Modifier.fillMaxWidth()
                                        .clickable {
                                            s.q = item
                                            submit()
                                        }
                                        .padding(vertical = 10.dp),
                                )
                                TextButton({
                                    app.put("searches", "")
                                    s.message = "历史已清空"
                                }) {
                                    Text("清空记录")
                                }
                            }
                        }
                    }
                    val grouped =
                        when (s.sort) {
                                1 -> s.results.sortedByDescending { it.field("year") }
                                2 -> s.results.sortedBy { it.raw.optLong("filesize") }
                                else -> s.results
                            }
                            .groupBy { it.group }
                            .values
                            .toList()
                    LazyVerticalGrid(
                        if (s.grid) GridCells.Adaptive(100.dp) else GridCells.Fixed(1),
                        Modifier.weight(1f),
                        contentPadding = PaddingValues(15.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(grouped) { versions ->
                            val b = versions.first()
                            val mod =
                                Modifier.fillMaxWidth()
                                    .clickable {
                                        s.selected = b
                                        s.versions = versions
                                    }
                                    .padding(vertical = 11.dp)
                            val label =
                                b.label + if (versions.size > 1) " · ${versions.size} 个版本" else ""
                            if (s.grid)
                                Column(mod) {
                                    RemoteCover(b, 90)
                                    Text(b.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(label, fontSize = 11.sp, color = Muted)
                                }
                            else
                                Column {
                                    Row(mod, verticalAlignment = Alignment.CenterVertically) {
                                        RemoteCover(b, 46)
                                        Column(Modifier.padding(start = 12.dp)) {
                                            Text(
                                                b.title,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                listOf(b.author, b.version)
                                                    .filter(String::isNotBlank)
                                                    .joinToString(" · "),
                                                fontSize = 13.sp,
                                                color = Muted,
                                                maxLines = 1,
                                            )
                                            Text(label, fontSize = 12.sp, color = Red)
                                        }
                                    }
                                    HorizontalDivider()
                                }
                        }
                        if (s.more)
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                TextButton({ submit(true) }, enabled = !s.loading) { Text("加载下一页") }
                            }
                    }
                }
            val selected = s.selected
            if (selected != null) {
                if (wide) VerticalDivider()
                Box(Modifier.weight(1f)) {
                    key(selected.ref) {
                        Details(
                            selected,
                            s.versions,
                            s.host,
                            { s.selected = it },
                            { s.selected = null },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Details(
    base: RemoteBook,
    versions: List<RemoteBook>,
    host: String,
    select: (RemoteBook) -> Unit,
    back: () -> Unit,
) {
    val app = Ctx.current
    val nav = Nav.current
    val scope = rememberCoroutineScope()
    var item by remember { mutableStateOf(base) }
    var available by remember { mutableStateOf(versions) }
    var saved by remember { mutableStateOf(base.raw.optInt("isSaved") == 1) }
    var send by remember { mutableStateOf(false) }
    val local = app.books.find { it.source == item.ref }
    LaunchedEffect(base.ref) {
        withContext(Dispatchers.IO) {
            val account = app.account(host)
            runCatching { eapi(host, "book/${base.ref}", account).getJSONObject("book") }
                .onSuccess {
                    item = RemoteBook(it)
                    saved =
                        it.optInt("isSaved") == 1 ||
                            it.optBoolean("isSaved") ||
                            it.optInt("is_saved") == 1
                }
            runCatching { eapi(host, "book/${base.ref}/formats", account) }
                .onSuccess { data ->
                    val extra =
                        data
                            .remoteList()
                            .filter { it.id.isNotBlank() && it.hash.isNotBlank() }
                            .map {
                                val fields = JSONObject(item.raw.toString())
                                for (k in it.raw.keys()) fields.put(k, it.raw.get(k))
                                RemoteBook(fields)
                            }
                    available = (versions + extra).distinctBy { it.ref }
                }
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Action(Icons.AutoMirrored.Outlined.ArrowBack, "返回搜索", back)
            Text("图书详情", Modifier.weight(1f))
            Action(if (saved) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder, "云端收藏") {
                scope.launch {
                    runCatching {
                            val op = if (saved) "unsave" else "save"
                            withContext(Dispatchers.IO) {
                                eapi(host, "user/book/${item.id}/$op", app.account(host))
                            }
                            saved = !saved
                        }
                        .onFailure { app.notice = it.message ?: "收藏失败" }
                }
            }
        }
        Column(
            Modifier.weight(1f).padding(horizontal = 19.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.padding(top = 12.dp)) {
                RemoteCover(item, 84)
                Column(Modifier.padding(start = 15.dp)) {
                    Text(item.title, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                    Text(item.author, fontSize = 14.sp, color = Muted)
                    Text(item.version, fontSize = 13.sp, color = Muted)
                    Text(item.label, color = Red, fontSize = 13.sp)
                }
            }
            for ((key, label) in
                listOf(
                    "isbn13" to "ISBN",
                    "isbn" to "ISBN",
                    "language" to "语言",
                    "pages" to "页数",
                )) if (item.field(key).isNotBlank())
                Text("$label　${item.field(key)}", fontSize = 14.sp)
            if (available.size > 1) {
                Text("版本与格式", fontWeight = FontWeight.SemiBold)
                available.forEach { v ->
                    Text(
                        v.version + "　" + v.label,
                        Modifier.fillMaxWidth().clickable { select(v) }.padding(vertical = 7.dp),
                        color = if (item.ref == v.ref) Red else Ink,
                    )
                }
            }
            if (item.field("description").isNotBlank()) {
                HorizontalDivider()
                Text("内容简介", fontWeight = FontWeight.Bold)
                Text(
                    Html.fromHtml(item.field("description"), 0).toString(),
                    fontSize = 15.sp,
                    lineHeight = 26.sp,
                )
            }
        }
        val allowed = item.ext in listOf("epub", "pdf")
        if (!allowed) Text("请选择 EPUB 或 PDF 版本", Modifier.padding(horizontal = 16.dp), color = Muted)
        Row(
            Modifier.fillMaxWidth().padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(
                { if (local != null) nav.read(local) else app.queue(item, false, host) },
                Modifier.weight(1f),
                enabled = allowed,
            ) {
                Text(if (local == null) "下载" else "阅读")
            }
            Button(
                { if (local != null) nav.send = local else send = true },
                Modifier.weight(1.5f),
                enabled = allowed,
            ) {
                Text("发送到 Kindle")
            }
        }
    }
    if (send)
        AlertDialog(
            onDismissRequest = { send = false },
            title = { Text("发送到 Kindle") },
            text = {
                Text(
                    "将先下载 ${item.label}，可能消耗下载额度。" +
                        if (app.get("keep", "1") == "1") "下载后加入书架。" else "投递后不保留临时文件。"
                )
            },
            confirmButton = {
                TextButton({
                    send = false
                    if (app.mail().password.isBlank()) nav.preferences = "Kindle 推送"
                    else app.queue(item, true, host)
                }) {
                    Text("继续")
                }
            },
            dismissButton = { TextButton({ send = false }) { Text("取消") } },
        )
}
