@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package com.codezyu.library

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlin.math.roundToInt
import kotlinx.coroutines.*
import org.readium.r2.shared.publication.services.content.*
import org.readium.r2.shared.publication.services.positions

data class SourceText(val lines: List<Passage>, val missing: List<String>, val sections: Int)

suspend fun LibraryApp.extract(b: Book): SourceText =
    withContext(Dispatchers.IO) {
        val lines = mutableListOf<Passage>()
        val missing = mutableListOf<String>()
        val total: Int
        if (b.pdf) {
            PDDocument.load(file(b)).use { doc ->
                val stripper = PDFTextStripper()
                total = doc.numberOfPages
                for (i in 1..total) {
                    ensureActive()
                    stripper.startPage = i
                    stripper.endPage = i
                    val s = runCatching { stripper.getText(doc).trim() }.getOrDefault("")
                    val label = "第 $i 页"
                    if (s.isBlank()) missing += label
                    else s.chunked(900).forEach { lines += Passage(label, it, (i - 1).toString()) }
                }
            }
        } else {
            val pub = library.open(file(b))
            try {
                val chapters = pub.readingOrder
                total = chapters.size
                val toc =
                    pub.tableOfContents.flatToc().associate {
                        it.href.toString().substringBefore('#') to it.title
                    }
                val keys = chapters.map { it.href.toString().substringBefore('#') }
                val names = chapters.mapIndexed { i, l -> toc[keys[i]] ?: l.title ?: "第 ${i+1} 节" }
                val seen = mutableSetOf<String>()
                val elements = pub.content()?.iterator() ?: error("无法读取图书正文")
                while (true) {
                    ensureActive()
                    val e = elements.nextOrNull() ?: break
                    if (e !is Content.TextElement || e.text.isBlank()) continue
                    val key = e.locator.href.toString().substringBefore('#')
                    seen += key
                    val label = names.getOrNull(keys.indexOf(key)) ?: e.locator.title ?: "正文"
                    e.text.trim().chunked(900).forEach { part ->
                        val loc = e.locator.copy(text = e.locator.text.copy(highlight = part))
                        lines += Passage(label, part, loc.toJSON().toString())
                    }
                }
                keys.forEachIndexed { i, key -> if (key !in seen) missing += names[i] }
            } finally {
                pub.close()
            }
        }
        SourceText(lines, missing, total)
    }

@Composable
fun Choices(labels: List<String>, selected: Int, choose: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        labels.forEachIndexed { i, l ->
            val active = selected == i
            Box(
                Modifier.heightIn(min = 46.dp)
                    .selectable(active, role = Role.RadioButton, onClick = { choose(i) }),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    l,
                    Modifier.background(
                            if (active) MaterialTheme.colorScheme.secondaryContainer else Buff,
                            RoundedCornerShape(9.dp),
                        )
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    fontSize = 14.sp,
                    color = if (active) Accent else Muted,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
}

@Composable
private fun Tune(
    r: Reading,
    name: String,
    key: String,
    default: Float,
    range: ClosedFloatingPointRange<Float>,
) {
    val value = r.opts.optDouble(key, default.toDouble()).toFloat()
    var live by remember(value) { mutableFloatStateOf(value) }
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(name, Modifier.widthIn(min = 44.dp), fontSize = 14.sp)
        Slider(
            live,
            { live = it },
            modifier = Modifier.weight(1f),
            valueRange = range,
            onValueChangeFinished = { r.option(key, live.toDouble()) },
        )
        Text(
            "${(live*100).roundToInt()}%",
            Modifier.widthIn(min = 44.dp),
            color = Muted,
            fontSize = 13.sp,
        )
    }
}

@Composable
fun ReaderPanel(r: Reading) {
    val scope = rememberCoroutineScope()
    val app = r.app
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<Passage>?>(null) }
    var error by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    fun find() {
        if (query.isBlank() || loading) return
        scope.launch {
            loading = true
            error = ""
            runCatching {
                    val data = app.extract(r.book)
                    if (data.lines.isEmpty()) error("未提取到可搜索的文字")
                    found = data.lines.filter { it.text.contains(query.trim(), true) }
                }
                .onFailure { error = it.message ?: "无法检索" }
            loading = false
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding()) {
        if (r.panel in listOf("目录", "书签笔记", "全文检索", "进度")) {
            val tabs = listOf("目录", "书签笔记", "全文检索", "进度")
            LibraryTabs(tabs, tabs.indexOf(r.panel)) { r.panel = tabs[it] }
            HorizontalDivider()
        }
        when (r.panel) {
            "排版" ->
                Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 22.dp)) {
                    Text("阅读偏好", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    if (!r.fixed) {
                        Row(Modifier.padding(vertical = 14.dp)) {
                            listOf("纯白", "纸色", "夜间", "浅绿").forEachIndexed { i, label ->
                                Column(
                                    Modifier.weight(1f)
                                        .selectable(
                                            i == r.tone,
                                            role = Role.RadioButton,
                                            onClick = { r.option("tone", i) },
                                        ),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Box(
                                        Modifier.size(38.dp)
                                            .background(readingColors[i], CircleShape)
                                            .border(
                                                if (i == r.tone) 2.dp else 1.dp,
                                                if (i == r.tone) Accent
                                                else Muted.copy(alpha = .34f),
                                                CircleShape,
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (i == r.tone)
                                            Icon(
                                                Icons.Outlined.Check,
                                                null,
                                                Modifier.size(18.dp),
                                                tint =
                                                    if (i == 2) Color.White else Color(0xff12574a),
                                            )
                                    }
                                    Text(
                                        label,
                                        fontSize = 13.sp,
                                        color = if (i == r.tone) Accent else Muted,
                                    )
                                }
                            }
                        }
                        Choices(
                            listOf("宋体", "黑体", "原书样式"),
                            if (r.opts.optBoolean("publisher")) 2
                            else if (r.opts.optBoolean("sans")) 1 else 0,
                        ) {
                            r.option("publisher", it == 2)
                            r.option("sans", it == 1)
                        }
                        Tune(r, "字号", "font", 1.15f, .7f..2.2f)
                        if (!r.opts.optBoolean("publisher")) {
                            Tune(r, "行距", "line", 1.8f, 1f..2.5f)
                            Tune(r, "段距", "space", .65f, 0f..2f)
                        }
                        Tune(r, "页边距", "margin", 1f, .5f..2f)
                    }
                    if (!r.fixed || r.book.pdf)
                        Choices(listOf("横向翻页", "纵向滚动"), if (r.opts.optBoolean("scroll")) 1 else 0) {
                            r.option("scroll", it == 1)
                        }
                    if (!r.opts.optBoolean("scroll"))
                        Choices(listOf("宽屏双页", "始终单页"), r.opts.optInt("columns")) {
                            r.option("columns", it)
                        }
                    Text(
                        "修改会自动保存到本书。设为默认后，其他未单独设置的书也会沿用。",
                        color = Muted,
                        fontSize = 12.sp,
                    )
                    Row {
                        TextButton({
                            app.put("default:${r.device}", r.opts.toString())
                            r.panel = ""
                        }) {
                            Text("设为默认")
                        }
                        if (r.book.category.isNotBlank())
                            TextButton({
                                app.put("group:${r.device}:${r.book.category}", r.opts.toString())
                                r.panel = ""
                            }) {
                                Text("应用到同分类")
                            }
                        TextButton({
                            app.prefs.edit().remove("display:${r.device}:${r.id}").apply()
                            r.opts = r.loadSettings()
                        }) {
                            Text("恢复")
                        }
                    }
                }
            "进度" -> {
                var v by remember { mutableFloatStateOf(r.percent / 100f) }
                Text("${(100*v).roundToInt()}%", Modifier.padding(top = 16.dp))
                Slider(
                    v,
                    { v = it },
                    onValueChangeFinished = {
                        scope.launch {
                            if (r.book.pdf)
                                r.jump(((r.pdf!!.pageCount - 1) * v).roundToInt().toString())
                            else {
                                val ps = r.pub!!.positions()
                                if (ps.isNotEmpty())
                                    r.jump(
                                        ps[(ps.size - 1).times(v).roundToInt()].toJSON().toString()
                                    )
                            }
                        }
                    },
                )
                TextButton({
                    r.percent = 100
                    r.save()
                    r.panel = ""
                }) {
                    Text("标为已读")
                }
            }
            "目录" -> {
                val toc = r.toc
                val current =
                    remember(r.current) {
                        if (r.book.pdf) r.current.toIntOrNull() ?: 0
                        else {
                            val href = r.current.locator()?.href?.toString()?.substringBefore('#')
                            toc.indexOfFirst { it.href.toString().substringBefore('#') == href }
                        }
                    }
                LazyColumn(
                    Modifier.heightIn(max = 445.dp),
                    state = rememberLazyListState((current - 1).coerceAtLeast(0)),
                ) {
                    if (r.book.pdf)
                        items(r.pdf!!.pageCount) { i ->
                            Text(
                                "第 ${i+1} 页",
                                color = if (i == current) Accent else Ink,
                                fontWeight =
                                    if (i == current) FontWeight.Bold else FontWeight.Normal,
                                modifier =
                                    Modifier.fillMaxWidth()
                                        .clickable { r.jump(i.toString()) }
                                        .padding(vertical = 12.dp),
                            )
                        }
                    else
                        itemsIndexed(toc) { i, link ->
                            Text(
                                link.title ?: "第 ${i+1} 节",
                                color = if (i == current) Accent else Ink,
                                fontWeight =
                                    if (i == current) FontWeight.Bold else FontWeight.Normal,
                                modifier =
                                    Modifier.fillMaxWidth()
                                        .clickable {
                                            r.epub?.go(link, false)
                                            r.panel = ""
                                        }
                                        .padding(vertical = 12.dp),
                            )
                        }
                }
            }
            else -> {
                val notes = r.panel == "书签笔记"
                if (notes) {
                    TextButton({ r.note = Passage("${r.percent}% · 笔记", "", r.current) }) {
                        Text("在当前位置添加笔记")
                    }
                } else {
                    InlineSearch(query, "搜索本书", { query = it }, { find() })
                    TextButton(::find) { Text(if (loading) "检索中…" else "查找") }
                    if (error.isNotEmpty()) Text(error)
                }
                val rows = if (notes) r.marks else found
                if (rows?.isEmpty() == true)
                    Text(if (notes) "还没有书签或笔记" else "未找到匹配内容", Modifier.padding(16.dp))
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    items(rows.orEmpty()) { p ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable { r.jump(p.place, true) }
                                .padding(vertical = 10.dp)
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(p.label, fontSize = 12.sp, color = Accent)
                                Text(p.text.trim(), maxLines = 5, overflow = TextOverflow.Ellipsis)
                            }
                            if (notes)
                                Action(Icons.Outlined.DeleteOutline, "删除") { r.mark(p, true) }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(18.dp))
    }
}
