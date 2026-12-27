@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.codezyu.library

import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.*

val Ctx = staticCompositionLocalOf<LibraryApp> { error("未初始化") }
val Nav = staticCompositionLocalOf<LibraryNav> { error("未初始化") }

class LibraryNav(start: Int) {
    val search = SearchState()
    var tab by mutableIntStateOf(start)
    var current by mutableStateOf<Book?>(null)
    var menu by mutableStateOf<Book?>(null)
    var send by mutableStateOf<Book?>(null)
    var preferences by mutableStateOf("")
    var openAssistant by mutableStateOf(false)

    fun read(b: Book, ai: Boolean = false) {
        openAssistant = ai
        current = b
    }
}

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // The reader recreates its navigator after reopening the selected local file.
        super.onCreate(null)
        enableEdgeToEdge()
        val app = application as LibraryApp
        val nav = LibraryNav(app.get("home", "1").toInt())
        savedInstanceState?.getString("book")?.let { id ->
            nav.current = app.books.find { it.id == id }
        }
        navigation = nav
        setContent {
            LibraryTheme {
                CompositionLocalProvider(Ctx provides app, Nav provides nav) {
                    Surface(Modifier.fillMaxSize()) { LibraryScreen() }
                }
            }
        }
    }

    private lateinit var navigation: LibraryNav

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("book", navigation.current?.id)
    }
}

@Composable
fun LibraryScreen() {
    val app = Ctx.current
    val nav = Nav.current
    val pages = rememberSaveableStateHolder()
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(app.notice) {
        val n = app.notice
        if (n.isNotBlank()) {
            snack.showSnackbar(n)
            if (app.notice == n) app.notice = ""
        }
    }
    val b = nav.current
    // The reader applies its own insets so a transient system bar never repaginates a book.
    val outerInsets = if (b == null) WindowInsets.safeDrawing else WindowInsets(0, 0, 0, 0)
    Box(Modifier.fillMaxSize().windowInsetsPadding(outerInsets)) {
        when {
            b != null -> key(b.id) { Reader(b) { nav.current = null } }
            nav.preferences.isNotBlank() -> SettingsPage(nav.preferences)
            else ->
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f)) {
                        pages.SaveableStateProvider(nav.tab) {
                            when (nav.tab) {
                                0 -> SearchPage()
                                1 -> Shelf()
                                else -> Profile()
                            }
                        }
                    }
                    HorizontalDivider()
                    MainNavigation(nav)
                }
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter))
        nav.menu?.let { BookMenu(it) }
        nav.send?.let { MailDialog(it) }
    }
}

@Composable
fun Action(icon: ImageVector, label: String, click: () -> Unit) =
    IconButton(onClick = click) { Icon(icon, label, Modifier.size(22.dp)) }

@Composable
fun Heading(text: String, detail: String = "", actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text,
                fontSize = 28.sp,
                lineHeight = 36.sp,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
            )
            if (detail.isNotBlank())
                Text(
                    detail,
                    Modifier.padding(start = 10.dp, top = 6.dp),
                    fontSize = 13.sp,
                    color = Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
        }
        actions()
    }
}

@Composable
fun InlineSearch(q: String, label: String, change: (String) -> Unit, submit: (() -> Unit)? = null) {
    TextField(
        q,
        change,
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp),
        singleLine = true,
        placeholder = {
            Text(label, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        leadingIcon = { Icon(Icons.Outlined.Search, null, Modifier.size(20.dp)) },
        trailingIcon =
            if (q.isEmpty()) null else ({ Action(Icons.Outlined.Close, "清空") { change("") } }),
        shape = RoundedCornerShape(12.dp),
        colors =
            TextFieldDefaults.colors(
                unfocusedContainerColor = Buff,
                focusedContainerColor = Buff,
                unfocusedIndicatorColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent,
            ),
        keyboardOptions =
            androidx.compose.foundation.text.KeyboardOptions(
                imeAction = androidx.compose.ui.text.input.ImeAction.Search
            ),
        keyboardActions =
            androidx.compose.foundation.text.KeyboardActions(onSearch = { submit?.invoke() }),
    )
}

@Composable
fun Cover(b: Book, width: Int = 48) {
    val app = Ctx.current
    val bitmap by
        produceState<android.graphics.Bitmap?>(null, b.id) {
            value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(app.cover(b.id).path) }
        }
    BookArtwork(bitmap, b.title, b.author, b.id, width)
}

@Composable
fun Shelf() {
    val app = Ctx.current
    val nav = Nav.current
    var searching by rememberSaveable { mutableStateOf(false) }
    var q by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("全部") }
    var grid by remember { mutableStateOf(app.get("grid") == "1") }
    var sorting by remember { mutableStateOf(false) }
    var sort by rememberSaveable { mutableStateOf("最近阅读") }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var group by remember { mutableStateOf(false) }
    val pick =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
            app.import(it)
        }
    fun choose() =
        pick.launch(
            arrayOf(
                "application/epub+zip",
                "application/pdf",
                "application/octet-stream",
                "application/zip",
            )
        )
    val list =
        app.books
            .filter {
                (filter == "全部" || filter == it.status || filter == it.category) &&
                    (it.title + it.author).contains(q, true)
            }
            .let {
                when (sort) {
                    "书名" -> it.sortedBy(Book::title)
                    "最近添加" -> it.sortedByDescending(Book::imported)
                    else ->
                        it.sortedWith(
                            compareByDescending<Book> { b -> b.opened }
                                .thenByDescending { b -> b.imported }
                        )
                }
            }
    BackHandler(searching || selected.isNotEmpty()) {
        selected = emptySet()
        searching = false
        q = ""
    }
    Column(Modifier.fillMaxSize()) {
        if (selected.isEmpty())
            Heading("书架", if (app.books.isEmpty()) "" else "${app.books.size} 本") {
                Action(Icons.Outlined.Search, "搜索书架") {
                    searching = !searching
                    if (!searching) q = ""
                }
                Action(
                    if (grid) Icons.AutoMirrored.Outlined.ViewList else Icons.Outlined.GridView,
                    "切换布局",
                ) {
                    grid = !grid
                    app.put("grid", if (grid) "1" else "0")
                }
                IconButton(onClick = { choose() }) {
                    Box(
                        Modifier.size(34.dp).background(Accent, RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Outlined.Add,
                            "导入图书",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        else
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Action(Icons.Outlined.Close, "取消选择") { selected = emptySet() }
                Text("已选 ${selected.size} 本", Modifier.weight(1f))
                TextButton(onClick = { group = true }) { Text("设置分类") }
            }
        if (searching) InlineSearch(q, "搜索书名、作者", { q = it })
        if (app.busy > 0) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (app.books.isEmpty()) {
            Column(
                Modifier.weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                LibraryMark(76.dp)
                Spacer(Modifier.height(21.dp))
                Text(
                    "从第一本书开始",
                    fontSize = 23.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Serif,
                )
                Text(
                    "选择手机或平板上的 EPUB、PDF，可多选",
                    Modifier.padding(top = 9.dp, bottom = 22.dp),
                    color = Muted,
                    fontSize = 14.sp,
                )
                Button(
                    onClick = { choose() },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Outlined.Add, null, Modifier.size(19.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("导入本地图书")
                }
                TextButton(onClick = { nav.tab = 0 }) { Text("去找书") }
            }
        } else {
            val labels =
                (listOf("全部", "在读", "未读", "已读") +
                        app.books.map { it.category }.filter(String::isNotBlank))
                    .distinct()
            Row(
                Modifier.padding(start = 19.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LibraryTabs(labels, labels.indexOf(filter), Modifier.weight(1f)) {
                    filter = labels[it]
                }
                Box {
                    TextButton(
                        onClick = { sorting = true },
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Text(sort, fontSize = 13.sp, color = Muted)
                        Icon(Icons.Outlined.ExpandMore, null, Modifier.size(16.dp), tint = Muted)
                    }
                    DropdownMenu(sorting, { sorting = false }) {
                        listOf("最近阅读", "最近添加", "书名").forEach {
                            DropdownMenuItem(
                                text = { Text(it) },
                                onClick = {
                                    sort = it
                                    sorting = false
                                },
                            )
                        }
                    }
                }
            }
            HorizontalDivider()
            if (list.isEmpty())
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(if (q.isNotEmpty()) "没有匹配的图书" else "这个分类下还没有书", color = Muted)
                }
            else {
                val resume =
                    list.firstOrNull()?.takeIf {
                        !searching && sort == "最近阅读" && it.opened > 0 && it.progress < 100
                    }
                LazyVerticalGrid(
                    if (grid) GridCells.Adaptive(94.dp) else GridCells.Adaptive(348.dp),
                    Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(17.dp),
                ) {
                    items(
                        list,
                        key = { it.id },
                        span = { if (it == resume) GridItemSpan(maxLineSpan) else GridItemSpan(1) },
                    ) { b ->
                        fun toggle() {
                            selected = if (b.id in selected) selected - b.id else selected + b.id
                        }
                        val mod =
                            Modifier.fillMaxWidth()
                                .combinedClickable(
                                    onLongClick = { toggle() },
                                    onClick = {
                                        if (selected.isNotEmpty()) toggle() else nav.read(b)
                                    },
                                )
                        ShelfEntry(b, b == resume, grid && b != resume, b.id in selected, mod)
                    }
                }
            }
        }
    }
    if (group)
        CategoryDialog { category ->
            if (category != null) {
                app.books
                    .filter { it.id in selected }
                    .forEach { app.update(it.copy(category = category)) }
                selected = emptySet()
                filter = "全部"
            }
            group = false
        }
}

@Composable
fun CategoryDialog(done: (String?) -> Unit) {
    var title by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { done(null) },
        title = { Text("设置分类") },
        text = {
            OutlinedTextField(
                title,
                { title = it },
                singleLine = true,
                placeholder = { Text("留空取消分类") },
            )
        },
        confirmButton = { TextButton({ done(title.trim()) }) { Text("保存") } },
        dismissButton = { TextButton({ done(null) }) { Text("取消") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookMenu(b: Book) {
    val app = Ctx.current
    val nav = Nav.current
    var grouping by remember { mutableStateOf(false) }
    ModalBottomSheet(
        onDismissRequest = { nav.menu = null },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth()
                .padding(horizontal = 20.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Cover(b)
                Column(Modifier.padding(start = 15.dp)) {
                    Text(b.title, fontWeight = FontWeight.SemiBold)
                    Text(b.author, color = Muted)
                }
            }
            Spacer(Modifier.height(10.dp))
            for (item in listOf("阅读", "AI 阅读助手", "发送到 Kindle", "设置分类", "分享文件", "其他应用打开")) {
                Text(
                    item,
                    Modifier.fillMaxWidth()
                        .clickable {
                            if (item == "设置分类") grouping = true
                            else {
                                nav.menu = null
                                when (item) {
                                    "阅读" -> nav.read(b)
                                    "AI 阅读助手" -> nav.read(b, true)
                                    "发送到 Kindle" -> nav.send = b
                                    else ->
                                        runCatching { app.share(b, item == "其他应用打开") }
                                            .onFailure { app.notice = "没有可打开此文件的应用" }
                                }
                            }
                        }
                        .padding(vertical = 14.dp),
                )
            }
            Spacer(Modifier.height(14.dp))
        }
    }
    if (grouping)
        CategoryDialog {
            if (it != null) app.update(b.copy(category = it))
            nav.menu = null
        }
}
