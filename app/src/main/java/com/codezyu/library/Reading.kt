@file:OptIn(
    org.readium.r2.shared.ExperimentalReadiumApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class,
)

package com.codezyu.library

import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentContainerView
import kotlin.math.*
import kotlinx.coroutines.*
import org.json.*
import org.readium.r2.navigator.Decoration
import org.readium.r2.navigator.epub.*
import org.readium.r2.navigator.input.*
import org.readium.r2.navigator.preferences.*
import org.readium.r2.navigator.preferences.Color as ReaderColor
import org.readium.r2.shared.publication.*
import org.readium.r2.shared.publication.epub.EpubLayout
import org.readium.r2.shared.publication.presentation.presentation

data class Passage(val label: String, val text: String, val place: String) {
    fun json() = JSONObject().put("label", label).put("text", text).put("place", place)

    companion object {
        fun read(o: JSONObject) =
            Passage(o.getString("label"), o.getString("text"), o.getString("place"))
    }
}

fun String.locator() = takeIf { it.startsWith("{") }?.let { Locator.fromJSON(JSONObject(it)) }

fun List<Link>.flatToc(): List<Link> = flatMap { listOf(it) + it.children.flatToc() }

class Reading(val app: LibraryApp, val book: Book, val device: String) {
    val id = book.id
    val ai by lazy { ReadingAI(app, book) }
    var pub by mutableStateOf<Publication?>(null)
    var pdf by mutableStateOf<PdfRenderer?>(null)
    var epub by mutableStateOf<EpubNavigatorFragment?>(null)
    val fixed
        get() = book.pdf || pub?.metadata?.presentation?.layout == EpubLayout.FIXED

    var current by mutableStateOf(app.get("position:$id"))
    var percent by mutableIntStateOf(book.progress)
    var chrome by mutableStateOf(true)
    var panel by mutableStateOf("")
    var citation by mutableStateOf("")
    var before: String? by mutableStateOf(null)
    var pageRequest by mutableStateOf<Int?>(null)
    var assistant by mutableStateOf(false)
    var peek by mutableStateOf(false)
    var full by mutableStateOf(false)
    var note by mutableStateOf<Passage?>(null)
    var selected by mutableStateOf<Passage?>(null)
    var opts by mutableStateOf(loadSettings())
    var marks by mutableStateOf(JSONArray(app.get("marks:$id", "[]")).objects().map(Passage::read))
    val toc
        get() = pub?.let { it.tableOfContents.flatToc().ifEmpty { it.readingOrder } }.orEmpty()

    val tone
        get() = opts.optInt("tone", 1)

    val pageColor
        get() = listOf(Color.White, Color(0xfff7f3e9), Color(0xff202120), Color(0xffe4eedf))[tone]

    fun loadSettings() =
        JSONObject(
            app.get(
                "display:$device:$id",
                app.get("group:$device:${book.category}", app.get("default:$device", "{}")),
            )
        )

    fun option(k: String, value: Any) {
        opts = JSONObject(opts.toString()).put(k, value)
        app.put("display:$device:$id", opts.toString())
    }

    fun mark(p: Passage, remove: Boolean = false) {
        marks = if (remove) marks - p else (listOf(p) + marks).distinct()
        app.put("marks:$id", JSONArray(marks.map(Passage::json)).toString())
    }

    fun jump(place: String, reference: Boolean = false) {
        if (reference && before == null) before = current
        citation = if (reference) place else ""
        if (book.pdf) pageRequest = place.toIntOrNull() ?: 0
        else place.locator()?.let { epub?.go(it, false) }
        panel = ""
    }

    fun save() {
        if (before != null) return
        app.put("position:$id", current)
        val existing = app.books.find { it.id == id } ?: return
        if (existing.progress != percent || existing.opened == 0L)
            app.update(existing.copy(progress = percent, opened = System.currentTimeMillis()))
    }

    fun epubPrefs(two: Boolean): EpubPreferences {
        val style = opts.optBoolean("publisher")
        return EpubPreferences(
            fontSize = opts.optDouble("font", 1.15),
            fontFamily =
                if (style) null
                else if (opts.optBoolean("sans")) FontFamily.SANS_SERIF else FontFamily.SERIF,
            theme =
                when (tone) {
                    1 -> Theme.SEPIA
                    2 -> Theme.DARK
                    else -> Theme.LIGHT
                },
            backgroundColor = ReaderColor(pageColor.toArgb()),
            publisherStyles = style,
            paragraphSpacing = opts.optDouble("space", 0.65),
            lineHeight = opts.optDouble("line", 1.8),
            pageMargins = opts.optDouble("margin", 1.0),
            scroll = !fixed && opts.optBoolean("scroll"),
            columnCount = if (two) ColumnCount.TWO else ColumnCount.ONE,
            spread = if (two) Spread.ALWAYS else Spread.NEVER,
        )
    }
}

@Composable
fun Reader(b: Book, close: () -> Unit) {
    val app = Ctx.current
    val nav = Nav.current
    val device =
        if (androidx.compose.ui.platform.LocalConfiguration.current.smallestScreenWidthDp >= 600)
            "tablet"
        else "phone"
    val r = remember { Reading(app, b, device) }
    LaunchedEffect(nav.openAssistant) {
        if (nav.openAssistant) {
            r.assistant = true
            r.peek = false
            nav.openAssistant = false
        }
    }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(b.id) {
        try {
            withContext(Dispatchers.IO) {
                if (b.pdf)
                    r.pdf =
                        PdfRenderer(
                            ParcelFileDescriptor.open(
                                app.file(b),
                                ParcelFileDescriptor.MODE_READ_ONLY,
                            )
                        )
                else r.pub = app.library.open(app.file(b))
            }
            app.update(b.copy(opened = System.currentTimeMillis()))
        } catch (e: Exception) {
            error = e.message ?: "无法打开这本书"
        }
    }
    DisposableEffect(r) {
        onDispose {
            r.save()
            r.pub?.close()
            r.pdf?.let { pdf ->
                app.scope.launch(Dispatchers.IO) { synchronized(pdf) { pdf.close() } }
            }
        }
    }
    fun back() {
        when {
            r.panel != "" -> r.panel = ""
            r.peek -> r.peek = false
            r.assistant -> {
                r.assistant = false
                r.full = false
            }
            r.before != null -> {
                val p = r.before!!
                r.before = null
                r.jump(p)
            }
            else -> close()
        }
    }
    BackHandler { back() }
    if (error.isNotBlank()) {
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(error)
            TextButton(onClick = close) { Text("回到书架") }
        }
        return
    }
    if (r.pub == null && r.pdf == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 720.dp
        val sidebar = wide && r.assistant && !r.peek
        val panelWidth = (maxWidth * .41f).coerceIn(320.dp, 435.dp)
        val readerWidth = if (sidebar) maxWidth - panelWidth else maxWidth
        val two =
            readerWidth >= 650.dp && r.opts.optInt("columns") != 1 && !r.opts.optBoolean("scroll")
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxHeight().background(r.pageColor)) {
                if (r.chrome)
                    Row(
                        Modifier.fillMaxWidth().background(Paper),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Action(Icons.AutoMirrored.Outlined.ArrowBack, "回到书架", close)
                        Text(
                            b.title,
                            Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.Medium,
                        )
                        Action(Icons.Outlined.Search, "全文检索") { r.panel = "全文检索" }
                        Action(Icons.Outlined.BookmarkBorder, "添加书签") {
                            r.mark(Passage("阅读进度 ${r.percent}%", "书签", r.current))
                            app.notice = "已添加书签"
                        }
                        Action(Icons.Outlined.MoreVert, "图书操作") {
                            nav.menu = app.books.firstOrNull { it.id == b.id } ?: b
                        }
                    }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (b.pdf) PdfView(r, two) else EpubView(r, two)
                    if (r.peek)
                        Button(
                            { r.peek = false },
                            Modifier.align(Alignment.BottomEnd).padding(14.dp),
                        ) {
                            Text("返回助手")
                        }
                }
                if (r.chrome || r.before != null) {
                    Row(
                        Modifier.fillMaxWidth().background(Paper),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceAround,
                    ) {
                        Action(Icons.AutoMirrored.Outlined.List, "目录与笔记") { r.panel = "目录" }
                        if (r.before != null)
                            TextButton({
                                val p = r.before!!
                                r.before = null
                                r.jump(p)
                            }) {
                                Text("回到原处")
                            }
                        else
                            Text(
                                "${r.percent}%",
                                fontSize = 13.sp,
                                color = Muted,
                                modifier = Modifier.clickable { r.panel = "进度" }.padding(8.dp),
                            )
                        TextButton({ r.panel = "排版" }) {
                            Text(if (r.fixed) "版式" else "Aa", fontSize = 17.sp)
                        }
                        TextButton({
                            r.peek = false
                            r.assistant = !r.assistant
                            r.full = false
                        }) {
                            Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(16.dp))
                            Text(" 助手")
                        }
                    }
                }
            }
            if (sidebar) VerticalDivider()
            if (sidebar) Assistant(r, true, Modifier.width(panelWidth).fillMaxHeight())
        }
        if (!wide && r.assistant && !r.peek) {
            Surface(
                Modifier.align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .fillMaxHeight(if (r.full) 1f else .74f),
                color = Paper,
                shadowElevation = 14.dp,
                shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
            ) {
                Assistant(r, false, Modifier.fillMaxSize())
            }
        }
        if (r.panel != "")
            ModalBottomSheet(
                { r.panel = "" },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            ) {
                ReaderPanel(r)
            }
        r.note?.let { src ->
            var body by remember { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { r.note = null },
                title = { Text("添加笔记") },
                text = {
                    Column {
                        Text(src.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        OutlinedTextField(body, { body = it }, placeholder = { Text("写下想法") })
                    }
                },
                confirmButton = {
                    TextButton({
                        r.mark(src.copy(text = src.text + "\n" + body))
                        r.note = null
                    }) {
                        Text("保存")
                    }
                },
            )
        }
    }
}

@Composable
private fun EpubView(r: Reading, two: Boolean) {
    val activity = LocalContext.current as FragmentActivity
    val manager = activity.supportFragmentManager
    val scope = rememberCoroutineScope()
    val frag = remember {
        val callback =
            object : ActionMode.Callback {
                override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                    menu.add(0, 31, 1, "划线")
                    menu.add(0, 32, 2, "笔记")
                    return true
                }

                override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false

                override fun onDestroyActionMode(mode: ActionMode) {}

                override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                    if (item.itemId !in 31..32) return false
                    scope.launch {
                        val loc = r.epub?.currentSelection()?.locator ?: return@launch
                        val src =
                            Passage(
                                "${r.percent}% · 选文",
                                loc.text.highlight.orEmpty(),
                                loc.toJSON().toString(),
                            )
                        if (item.itemId == 31) r.mark(src) else r.note = src
                        mode.finish()
                    }
                    return true
                }
            }
        val factory =
            EpubNavigatorFactory(r.pub!!)
                .createFragmentFactory(
                    initialLocator = r.current.locator(),
                    initialPreferences = r.epubPrefs(two),
                    configuration =
                        EpubNavigatorFragment.Configuration(
                            selectionActionModeCallback = callback,
                            shouldApplyInsetsPadding = false,
                        ),
                )
        factory.instantiate(activity.classLoader, EpubNavigatorFragment::class.java.name)
            as EpubNavigatorFragment
    }
    AndroidView(
        factory = { ctx -> FragmentContainerView(ctx).apply { id = R.id.epub_host } },
        modifier = Modifier.fillMaxSize(),
        onRelease = {
            if (frag.isAdded && !manager.isDestroyed)
                manager.beginTransaction().remove(frag).commitNowAllowingStateLoss()
        },
        update = { container ->
            if (!frag.isAdded) {
                manager
                    .beginTransaction()
                    .add(container, frag, "reader")
                    .commitNowAllowingStateLoss()
                r.epub = frag
                frag.addInputListener(
                    object : InputListener {
                        override fun onTap(event: TapEvent): Boolean {
                            val x = event.point.x / container.width
                            when {
                                x < .23f -> frag.goBackward(true)
                                x > .77f -> frag.goForward(true)
                                else -> r.chrome = !r.chrome
                            }
                            return true
                        }
                    }
                )
            }
        },
    )
    LaunchedEffect(frag, r.opts, two) { frag.submitPreferences(r.epubPrefs(two)) }
    LaunchedEffect(frag) {
        frag.currentLocator.collect { loc ->
            r.current = loc.toJSON().toString()
            val order = r.pub!!.readingOrder
            val index =
                order.indexOfFirst {
                    it.href.toString().substringBefore('#') ==
                        loc.href.toString().substringBefore('#')
                }
            val p =
                loc.locations.totalProgression
                    ?: ((index.coerceAtLeast(0) + (loc.locations.progression ?: 0.0)) /
                        order.size.coerceAtLeast(1))
            r.percent = (p * 100).roundToInt().coerceIn(0, 100)
            r.save()
        }
    }
    LaunchedEffect(r.marks, r.citation) {
        val targets =
            r.marks.map { it.place }.filter { it.locator()?.text?.highlight != null } + r.citation
        frag.applyDecorations(
            targets.mapIndexedNotNull { i, s ->
                s.locator()?.let {
                    Decoration(i.toString(), it, Decoration.Style.Highlight(0xfff3c763.toInt()))
                }
            },
            "library",
        )
    }
}

@Composable
private fun PdfView(r: Reading, two: Boolean) {
    val pdf = r.pdf!!
    val count = pdf.pageCount
    val columns = if (two) 2 else 1
    val total = (count + columns - 1) / columns
    val scroll = r.opts.optBoolean("scroll")
    val index = (r.current.toIntOrNull() ?: 0).coerceIn(0, count - 1)
    key(columns, scroll) {
        fun track(i: Int) {
            val existing = r.current.toIntOrNull()
            if (existing == null || existing / columns != i) r.current = (i * columns).toString()
            r.percent = (minOf(count, (i + 1) * columns) * 100f / count).roundToInt()
            r.save()
        }
        if (scroll) {
            val list = rememberLazyListState(index)
            LaunchedEffect(list) {
                snapshotFlow { list.firstVisibleItemIndex }.collect { track(it) }
            }
            LaunchedEffect(r.pageRequest) {
                r.pageRequest?.let {
                    list.scrollToItem(it)
                    r.pageRequest = null
                }
            }
            LazyColumn(
                Modifier.fillMaxSize(),
                state = list,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(count) { PdfPage(r, it, true) }
            }
        } else {
            val pager = rememberPagerState(index / columns) { total }
            LaunchedEffect(pager) { snapshotFlow { pager.currentPage }.collect { track(it) } }
            LaunchedEffect(r.pageRequest) {
                r.pageRequest?.let {
                    pager.scrollToPage(it / columns)
                    r.current = it.toString()
                    r.pageRequest = null
                }
            }
            HorizontalPager(pager, Modifier.fillMaxSize()) { at ->
                Row(Modifier.fillMaxSize()) {
                    for (i in 0 until columns) Box(Modifier.weight(1f).fillMaxHeight()) {
                        if (at * columns + i < count) PdfPage(r, at * columns + i, false)
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfPage(r: Reading, index: Int, scroll: Boolean) {
    val pdf = r.pdf!!
    BoxWithConstraints(
        Modifier.fillMaxWidth().then(if (scroll) Modifier else Modifier.fillMaxHeight()),
        contentAlignment = Alignment.Center,
    ) {
        val w = constraints.maxWidth.coerceIn(720, 2000)
        val bmp by
            produceState<android.graphics.Bitmap?>(null, index, w) {
                value =
                    withContext(Dispatchers.IO) {
                        synchronized(pdf) { pdf.openPage(index).use { it.renderBitmap(w) } }
                    }
            }
        var scale by remember { mutableFloatStateOf(1f) }
        var shift by remember { mutableStateOf(Offset.Zero) }
        val state = rememberTransformableState { zoom, pan, _ ->
            scale = (scale * zoom).coerceIn(1f, 4f)
            shift = if (scale <= 1f) Offset.Zero else shift + pan
        }
        val image = bmp
        if (image == null)
            Box(Modifier.fillMaxWidth().aspectRatio(.72f), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        else
            Image(
                image.asImageBitmap(),
                "第 ${index+1} 页",
                Modifier.fillMaxWidth()
                    .then(
                        if (scroll) Modifier.aspectRatio(image.width.toFloat() / image.height)
                        else Modifier.fillMaxHeight()
                    )
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = shift.x
                        translationY = shift.y
                    }
                    .transformable(state, canPan = { scale > 1f })
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { r.chrome = !r.chrome },
                            onDoubleTap = {
                                scale = if (scale == 1f) 2f else 1f
                                shift = Offset.Zero
                            },
                        )
                    },
            )
    }
}
