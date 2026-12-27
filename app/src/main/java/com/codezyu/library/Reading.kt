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
import android.view.ViewConfiguration
import android.view.ViewTreeObserver
import android.view.animation.DecelerateInterpolator
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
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
import org.readium.r2.navigator.preferences.ReadingProgression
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

internal val readingColors =
    listOf(Color.White, Color(0xfff7f3e9), Color(0xff202120), Color(0xffe4eedf))

class Reading(val app: LibraryApp, val book: Book, val device: String) {
    val id = book.id
    val ai by lazy { app.summaries[id] ?: ReadingAI(app, book) }
    var pub by mutableStateOf<Publication?>(null)
    var pdf by mutableStateOf<PdfRenderer?>(null)
    var epub by mutableStateOf<EpubNavigatorFragment?>(null)
    val fixed
        get() = book.pdf || pub?.metadata?.presentation?.layout == EpubLayout.FIXED

    var current by mutableStateOf(app.get("position:$id"))
    var percent by mutableIntStateOf(book.progress)
    var chrome by mutableStateOf(false)
    var turn by mutableStateOf<TurnCue?>(null)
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
        get() = readingColors[tone]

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

    fun tap(fraction: Float, move: (Int) -> Boolean) {
        val step = tapStep(fraction)
        if (step == 0) {
            turn = null
            chrome = !chrome
        } else {
            turn = TurnCue(step, move(step))
        }
    }

    fun jump(place: String, reference: Boolean = false) {
        if (reference && before == null) before = current
        if (reference) chrome = true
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

internal fun tapStep(x: Float) =
    when {
        x < .23f -> -1
        x > .77f -> 1
        else -> 0
    }

// A new tap restarts the cue, including consecutive turns in the same direction.
class TurnCue(val step: Int, val moved: Boolean) {
    val label =
        when {
            step > 0 -> if (moved) "下一页" else "已是最后一页"
            else -> if (moved) "上一页" else "已是第一页"
        }
}

@Composable
private fun BoxScope.TurnFeedback(r: Reading) {
    val cue = r.turn ?: return
    val phase = remember(cue) { Animatable(0f) }
    LaunchedEffect(cue) {
        phase.animateTo(1f, tween(150))
        delay(if (cue.moved) 370 else 650)
        phase.animateTo(2f, tween(180))
        if (r.turn === cue) r.turn = null
    }
    val next = cue.step > 0
    Row(
        Modifier.align(if (next) Alignment.BottomEnd else Alignment.BottomStart)
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .graphicsLayer {
                alpha = (1f - abs(phase.value - 1f)).coerceIn(0f, 1f)
                translationX = cue.step * (1f - phase.value) * 20.dp.toPx()
            }
            .background(Color(0xff182621).copy(alpha = .87f), RoundedCornerShape(18.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (!next)
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, null, Modifier.size(16.dp), Color.White)
        Text(cue.label, color = Color.White, fontSize = 13.sp, lineHeight = 18.sp)
        if (next)
            Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, Modifier.size(16.dp), Color.White)
    }
}

@Composable
private fun ImmersiveReading() {
    val window = (LocalContext.current as FragmentActivity).window
    DisposableEffect(window) {
        val decor = window.decorView
        val controller = WindowCompat.getInsetsController(window, decor)
        val previousBehavior = controller.systemBarsBehavior
        val bars = WindowInsetsCompat.Type.systemBars()
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(bars)
        val focus =
            ViewTreeObserver.OnWindowFocusChangeListener { focused ->
                if (focused) controller.hide(bars)
            }
        decor.viewTreeObserver.addOnWindowFocusChangeListener(focus)
        onDispose {
            decor.viewTreeObserver.removeOnWindowFocusChangeListener(focus)
            controller.systemBarsBehavior = previousBehavior
            controller.show(bars)
        }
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
    val night = r.tone == 2
    val window = (LocalContext.current as FragmentActivity).window
    DisposableEffect(window, night) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val status = controller.isAppearanceLightStatusBars
        val navigation = controller.isAppearanceLightNavigationBars
        controller.isAppearanceLightStatusBars = !night
        controller.isAppearanceLightNavigationBars = !night
        onDispose {
            controller.isAppearanceLightStatusBars = status
            controller.isAppearanceLightNavigationBars = navigation
        }
    }
    LibraryTheme(dark = night) {
        CompositionLocalProvider(LocalContentColor provides Ink) { ReaderBody(r, close) }
    }
}

@Composable
private fun ReaderBody(r: Reading, close: () -> Unit) {
    val b = r.book
    val app = r.app
    val nav = Nav.current
    val immersive = !r.chrome && !r.assistant && r.panel.isEmpty() && r.note == null
    if (immersive) ImmersiveReading()
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .background(if (immersive) r.pageColor else Paper)
            .windowInsetsPadding(
                if (immersive) WindowInsets.displayCutout else WindowInsets.safeDrawing
            )
    ) {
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
                        val location = remember(r.current) { readingLocation(b, r.current) }
                        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                            Text(
                                b.title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 16.sp,
                            )
                            if (location.isNotBlank())
                                Text(
                                    location,
                                    color = Muted,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                        }
                        Action(Icons.Outlined.Search, "全文检索") { r.panel = "全文检索" }
                        Action(Icons.Outlined.BookmarkBorder, "添加书签") {
                            r.mark(Passage("阅读进度 ${r.percent}%", "书签", r.current))
                            app.notice = "已添加书签"
                        }
                        Action(Icons.Outlined.MoreVert, "图书操作") {
                            nav.menu = app.books.firstOrNull { it.id == b.id } ?: b
                        }
                    }
                Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                    if (b.pdf) PdfView(r, two) else EpubView(r, two)
                    TurnFeedback(r)
                    if (r.peek)
                        Button(
                            { r.peek = false },
                            Modifier.align(Alignment.BottomEnd).padding(14.dp),
                        ) {
                            Text("返回助手")
                        }
                }
                if (r.chrome) ReaderTools(r)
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
private fun ReaderTools(r: Reading) {
    Column(Modifier.fillMaxWidth().background(Paper)) {
        ProgressRule(r.percent, Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            @Composable
            fun RowScope.control(
                label: String,
                description: String,
                active: Boolean = false,
                icon: @Composable () -> Unit,
                click: () -> Unit,
            ) {
                Column(
                    Modifier.weight(1f)
                        .clickable(onClickLabel = description, onClick = click)
                        .padding(vertical = 9.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CompositionLocalProvider(
                        LocalContentColor provides if (active) Accent else Ink
                    ) {
                        Box(Modifier.height(25.dp), contentAlignment = Alignment.Center) { icon() }
                        Text(
                            label,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
            control("目录", "目录与笔记", icon = { Icon(Icons.AutoMirrored.Outlined.List, null) }) {
                r.panel = "目录"
            }
            if (r.before != null)
                control(
                    "回到原处",
                    "回到原处",
                    active = true,
                    icon = { Icon(Icons.AutoMirrored.Outlined.ArrowBack, null) },
                ) {
                    val p = r.before ?: return@control
                    r.before = null
                    r.jump(p)
                }
            else
                control(
                    "进度",
                    "阅读进度",
                    icon = {
                        Text("${r.percent}%", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    },
                ) {
                    r.panel = "进度"
                }
            control(
                if (r.fixed) "版式" else "排版",
                "阅读偏好",
                icon = {
                    if (r.fixed) Icon(Icons.Outlined.AutoStories, null)
                    else Text("Aa", fontSize = 20.sp, fontWeight = FontWeight.Medium)
                },
            ) {
                r.panel = "排版"
            }
            control(
                "助手",
                "AI 阅读助手",
                active = r.assistant,
                icon = { Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(21.dp)) },
            ) {
                r.peek = false
                r.assistant = !r.assistant
                r.full = false
            }
        }
    }
}

@Composable
private fun EpubView(r: Reading, two: Boolean) {
    val activity = LocalContext.current as FragmentActivity
    val manager = activity.supportFragmentManager
    val scope = rememberCoroutineScope()
    val boundaries = remember {
        object : EpubNavigatorFragment.PaginationListener {
            var first = false
            var last = false
            var previousInChapter = false
            var nextInChapter = false

            override fun onPageChanged(pageIndex: Int, totalPages: Int, locator: Locator) {
                val order = r.pub!!.readingOrder
                val href = locator.href.toString().substringBefore('#')
                val rtl = r.epub?.settings?.value?.readingProgression == ReadingProgression.RTL
                val index = if (rtl) totalPages - 1 - pageIndex else pageIndex
                previousInChapter = index > 0
                nextInChapter = index < totalPages - 1
                first = index == 0 && order.first().href.toString().substringBefore('#') == href
                last =
                    index == totalPages - 1 &&
                        order.last().href.toString().substringBefore('#') == href
            }
        }
    }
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
                    paginationListener = boundaries,
                    configuration =
                        EpubNavigatorFragment.Configuration(
                            // Readium also treats short diagonal scrolls as chapter swipes.
                            disablePageTurnsWhileScrolling = true,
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
                        private val swipe =
                            ChapterSwipe(ViewConfiguration.get(container.context).scaledTouchSlop)

                        private val scrolling
                            get() = !r.fixed && frag.settings.value.scroll

                        // Disabling Readium's scroll-mode swipes also disables goForward/Backward.
                        private fun changeChapter(step: Int): Boolean {
                            val pub = r.pub!!
                            val href = frag.currentLocator.value.href.removeFragment()
                            val index = pub.readingOrder.indexOfFirstWithHref(href) ?: return false
                            val link = pub.readingOrder.getOrNull(index + step) ?: return false
                            val target = pub.locatorFromLink(link) ?: return false
                            return frag.go(
                                if (step < 0) target.copyWithLocations(progression = 1.0)
                                else target,
                                animated = true,
                            )
                        }

                        override fun onDrag(event: DragEvent): Boolean {
                            if (!scrolling) return false
                            val step =
                                swipe.step(
                                    event.type,
                                    event.offset.x,
                                    event.offset.y,
                                    container.width,
                                    frag.settings.value.readingProgression == ReadingProgression.RTL,
                                )
                            return step != 0 && changeChapter(step)
                        }

                        override fun onTap(event: TapEvent): Boolean {
                            r.tap(event.point.x / container.width) { step ->
                                if (scrolling) return@tap changeChapter(step)
                                val next = step > 0
                                val inside =
                                    if (next) boundaries.nextInChapter
                                    else boundaries.previousInChapter
                                val moved =
                                    if (next) frag.goForward(true) && !boundaries.last
                                    else frag.goBackward(true) && !boundaries.first
                                // Readium animates resource changes but jumps within an HTML
                                // chapter.
                                if (moved && inside && !r.fixed && !r.opts.optBoolean("scroll")) {
                                    container.animate().cancel()
                                    container.translationX = step * container.width * .12f
                                    container.alpha = .6f
                                    container
                                        .animate()
                                        .translationX(0f)
                                        .alpha(1f)
                                        .setInterpolator(DecelerateInterpolator())
                                        .setDuration(210L)
                                        .start()
                                }
                                moved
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
    val scope = rememberCoroutineScope()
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
                items(count) { page ->
                    PdfPage(r, page, true) { fraction ->
                        r.tap(fraction) { step ->
                            val canMove =
                                if (step > 0) list.canScrollForward else list.canScrollBackward
                            if (canMove)
                                scope.launch {
                                    list.animateScrollBy(
                                        step * list.layoutInfo.viewportSize.height * .9f,
                                        tween(260),
                                    )
                                }
                            canMove
                        }
                    }
                }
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
                        if (at * columns + i < count)
                            PdfPage(r, at * columns + i, false) { fraction ->
                                r.tap((i + fraction) / columns) { step ->
                                    val target = pager.currentPage + step
                                    if (target in 0 until total) {
                                        scope.launch {
                                            pager.animateScrollToPage(
                                                target,
                                                animationSpec = tween(260),
                                            )
                                        }
                                        true
                                    } else false
                                }
                            }
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfPage(r: Reading, index: Int, scroll: Boolean, tap: (Float) -> Unit) {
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
                    .pointerInput(index, scroll) {
                        detectTapGestures(
                            onTap = { tap(if (scale > 1f) .5f else it.x / size.width) },
                            onDoubleTap = {
                                scale = if (scale == 1f) 2f else 1f
                                shift = Offset.Zero
                            },
                        )
                    },
            )
    }
}
