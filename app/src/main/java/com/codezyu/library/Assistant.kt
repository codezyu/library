package com.codezyu.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import org.json.*

object Retrieval {
    init {
        System.loadLibrary("librarycore")
    }

    external fun rank(query: String, paragraphs: String, limit: Int): IntArray
}

fun splitPassages(lines: List<Passage>, budget: Int): List<List<Passage>> {
    val groups = mutableListOf<List<Passage>>()
    var group = mutableListOf<Passage>()
    var used = 0
    for (line in lines) {
        val length = line.text.length + line.label.length + 8
        if (group.isNotEmpty() && used + length > budget) {
            groups += group
            group = mutableListOf()
            used = 0
        }
        group += line
        used += length
    }
    if (group.isNotEmpty()) groups += group
    return groups
}

data class Exchange(
    val question: String,
    val answer: String,
    val refs: List<Passage>,
    val coverage: String,
) {
    fun json() =
        JSONObject()
            .put("q", question)
            .put("a", answer)
            .put("coverage", coverage)
            .put("refs", JSONArray(refs.map(Passage::json)))

    companion object {
        fun read(o: JSONObject) =
            Exchange(
                o.getString("q"),
                o.getString("a"),
                o.getJSONArray("refs").objects().map(Passage::read),
                o.optString("coverage"),
            )
    }
}

internal fun numbered(lines: List<Passage>) =
    lines.mapIndexed { i, p -> "[${i+1}] ${p.label} ${p.text}" }.joinToString("\n")

internal fun range(lines: List<Passage>) =
    listOf(lines.first().label, lines.last().label).distinct().joinToString(" 至 ")

private val cite = Regex("""\[(\d+)]""")

fun cited(answer: String, sources: List<Passage>) =
    cite
        .findAll(answer)
        .mapNotNull { match ->
            match.groupValues[1].toIntOrNull()?.takeIf { it in 1..sources.size }
        }
        .distinct()
        .toList()

class ReadingAI(
    val app: LibraryApp,
    val book: Book,
    private val completion: ((ReadingRequest) -> String)? = null,
) {
    private val dir = File(app.filesDir, "assistant/${book.id}").apply { mkdirs() }
    private val history = File(dir, "chat.json")
    private val digest = File(dir, "summary.json")
    private val work = File(dir, "summary-progress.json")
    private val session =
        app.get("session:${book.id}").ifBlank {
            UUID.randomUUID().toString().also { app.put("session:${book.id}", it) }
        }
    var tab by mutableIntStateOf(if (work.isFile) 1 else 0)
    var draft by mutableStateOf("")
    var status by mutableStateOf("")
    var running by mutableStateOf(false)
    var chats by
        mutableStateOf(
            if (history.exists()) JSONArray(history.readText()).objects().map(Exchange::read)
            else emptyList()
        )
    var resumeLabel by mutableStateOf(SummaryDraft(work).resumeLabel)
    var summary by
        mutableStateOf(
            SummaryDraft(work).preview()
                ?: if (digest.exists()) Exchange.read(JSONObject(digest.readText())) else null
        )
    private var source: SourceText? = null
    val configured
        get() = app.get("model").isNotBlank() && app.secret("go").isNotBlank()

    suspend fun start(summarize: Boolean) {
        if (running) return
        running = true
        status = "正在提取本书文字…"
        val question = draft.trim()
        // Keep a single set of instructions throughout this run, even if edited mid-summary.
        val prompts = app.prompts.value
        try {
            val result =
                withContext(Dispatchers.IO) {
                    val data = source ?: app.extract(book).also { source = it }
                    val lines = data.lines
                    check(lines.isNotEmpty()) { "未提取到文字，暂不识别扫描件与图片" }
                    val go = GoService(app.secret("go"), app.get("model"), session)
                    val limit = app.get("inputLimit").toIntOrNull()?.takeIf { it > 0 } ?: 16000
                    val budget = (limit / 3).coerceIn(1800, 24000)
                    val effort = app.get("effort")
                    var coverage =
                        "${data.sections-data.missing.size} / ${data.sections} 个章节或页含文字 · 未分析图片"
                    if (data.missing.isNotEmpty())
                        coverage += "\n未提取文字：${data.missing.joinToString("、")}"
                    suspend fun call(prompt: String): String {
                        currentCoroutineContext().ensureActive()
                        val request = ReadingRequest(prompts[PromptKind.SYSTEM], prompt)
                        return completion?.invoke(request) ?: go.complete(request, effort)
                    }
                    if (summarize) {
                        SummaryDraft(work)
                            .build(
                                book.title,
                                lines,
                                budget,
                                coverage,
                                data.missing.isNotEmpty(),
                                prompts,
                                progress = { message ->
                                    withContext(Dispatchers.Main) { status = message }
                                },
                                call = { call(it) },
                            )
                    } else {
                        val batches = splitPassages(lines, budget)
                        val context =
                            chats.takeLast(3).joinToString("\n") {
                                it.question + "\n" + it.answer.take(500)
                            }
                        val chosen =
                            if (batches.size == 1) lines
                            else {
                                val query = question + " " + chats.lastOrNull()?.question.orEmpty()
                                val ranked =
                                    Retrieval.rank(
                                        query,
                                        lines.joinToString("\u001e") {
                                            it.text.replace('\u001e', ' ')
                                        },
                                        60,
                                    )
                                val picks = linkedSetOf<Int>()
                                var used = 0
                                fun add(i: Int) {
                                    val p = lines.getOrNull(i) ?: return
                                    val length = p.text.length + p.label.length + 8
                                    if (used + length <= budget && picks.add(i)) used += length
                                }
                                if (
                                    Regex("全书|开头|开篇|首章|结尾|最后|结局|第一章|末章|主题")
                                        .containsMatchIn(question)
                                ) {
                                    add(0)
                                    add(lines.lastIndex)
                                    for (i in 1..6) add(i * lines.size / 7)
                                }
                                ranked.forEach { add(it) }
                                if (picks.isEmpty()) for (i in 0..12) add(i * lines.size / 13)
                                ranked.forEach {
                                    add(it - 1)
                                    add(it + 1)
                                }
                                picks.sorted().map { lines[it] }
                            }
                        withContext(Dispatchers.Main) { status = "正在核对 ${chosen.size} 段原文…" }
                        val text =
                            call(prompts.question(book.title, context, numbered(chosen), question))
                        val ids = cited(text, chosen)
                        val answer =
                            cite.replace(text) { m ->
                                val i = ids.indexOf(m.groupValues[1].toIntOrNull())
                                if (i < 0) "" else "[${i+1}]"
                            }
                        Exchange(
                            question,
                            answer,
                            ids.map { chosen[it - 1] },
                            coverage + "\n本次引用候选 ${chosen.size} / ${lines.size} 段",
                        )
                    }
                }
            if (summarize) {
                withContext(Dispatchers.IO) {
                    digest.writeSummary(result.json())
                    work.delete()
                }
                resumeLabel = null
                summary = result
            } else {
                val next = chats + result
                withContext(Dispatchers.IO) {
                    history.writeText(JSONArray(next.map(Exchange::json)).toString())
                }
                chats = next
                draft = ""
            }
            status = ""
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (summarize) {
                val saved = withContext(Dispatchers.IO) { SummaryDraft(work) }
                resumeLabel = saved.resumeLabel
                saved.preview()?.let { summary = it }
                status = summaryError(e) + (if (resumeLabel != null) "，可继续上次的任务" else "")
            } else status = e.message ?: "服务请求失败"
        } finally {
            running = false
        }
    }
}

@Composable
fun Assistant(r: Reading, wide: Boolean, modifier: Modifier) {
    val ai = r.ai
    val app = r.app
    val questions = app.prompts.value.questions
    var editingPrompts by remember { mutableStateOf(false) }
    if (editingPrompts) {
        PromptEditor(if (ai.tab == 0) PromptKind.QUICK else PromptKind.OVERVIEW) {
            editingPrompts = false
        }
    }
    var confirm by remember { mutableStateOf<Boolean?>(null) }
    val list = rememberScrollState()
    fun submit(sum: Boolean) {
        if (!ai.configured) {
            ai.status = "请先在「我的 → AI 阅读助手」配置 OpenCode Go"
            return
        }
        if (app.get("consent") != "yes") {
            confirm = sum
            return
        }
        if (sum) SummaryService.begin(app, ai) else app.scope.launch { ai.start(false) }
    }
    fun visit(p: Passage) {
        r.jump(p.place, true)
        r.peek = !wide
    }
    BackHandler { if (r.full) r.full = false else r.assistant = false }
    LaunchedEffect(ai.chats.size, ai.tab) {
        if (ai.tab == 0) list.scrollTo(list.maxValue) else list.scrollTo(0)
    }
    Column(modifier.background(Paper).padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.AutoAwesome, null, tint = Accent, modifier = Modifier.size(21.dp))
            Text(
                "AI 阅读助手",
                Modifier.weight(1f).padding(start = 8.dp),
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            TextButton(onClick = { editingPrompts = true }) { Text("提示词") }
            if (!wide)
                Action(
                    if (r.full) Icons.Outlined.FullscreenExit else Icons.Outlined.Fullscreen,
                    "展开或收起",
                ) {
                    r.full = !r.full
                }
            Action(Icons.Outlined.Close, "关闭") { r.assistant = false }
        }
        LibraryTabs(listOf("问这本书", "全书摘要"), ai.tab) { ai.tab = it }
        HorizontalDivider()
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(list),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val entries = if (ai.tab == 0) ai.chats else listOfNotNull(ai.summary)
            if (entries.isEmpty()) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Cover(r.book, 42)
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(
                            r.book.title,
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (r.book.author.isNotBlank())
                            Text(
                                r.book.author,
                                fontSize = 13.sp,
                                color = Muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                    }
                }
                Text(
                    if (ai.tab == 0) "从本书原文中查找依据，点击出处返回对应段落。" else "归纳全书概览、核心要点和分章摘要。",
                    color = Muted,
                )
                if (ai.tab == 0)
                    for (q in questions) {
                        Text(
                            q,
                            Modifier.clickable { ai.draft = q }.padding(vertical = 6.dp),
                            color = Accent,
                        )
                    }
            }
            for (entry in entries) {
                Text(
                    entry.question,
                    Modifier.align(Alignment.End)
                        .background(Buff, RoundedCornerShape(13.dp, 13.dp, 3.dp, 13.dp))
                        .padding(11.dp),
                )
                val linkColor = Accent
                val links =
                    androidx.compose.ui.text.buildAnnotatedString {
                        append(entry.answer)
                        if (ai.tab == 0)
                            cite.findAll(entry.answer).forEach { m ->
                                val p =
                                    entry.refs.getOrNull(m.groupValues[1].toInt() - 1)
                                        ?: return@forEach
                                addLink(
                                    androidx.compose.ui.text.LinkAnnotation.Clickable(
                                        m.value,
                                        androidx.compose.ui.text.TextLinkStyles(
                                            style =
                                                androidx.compose.ui.text.SpanStyle(
                                                    color = linkColor,
                                                    fontWeight = FontWeight.Bold,
                                                )
                                        ),
                                    ) {
                                        visit(p)
                                    },
                                    m.range.first,
                                    m.range.last + 1,
                                )
                            }
                    }
                Text(links, fontSize = 16.sp, lineHeight = 28.sp)
                if (entry.refs.isNotEmpty())
                    Text("原文出处", color = Muted, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                for ((i, p) in entry.refs.withIndex()) {
                    Text(
                        "${i+1}　${p.label}  ›",
                        Modifier.fillMaxWidth().clickable { visit(p) }.padding(vertical = 4.dp),
                        color = Accent,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(entry.coverage, fontSize = 12.sp, color = Muted)
                HorizontalDivider()
            }
        }
        if (ai.running) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (ai.status.isNotEmpty()) Text(ai.status, fontSize = 13.sp, color = Accent, maxLines = 4)
        if (ai.tab == 0)
            OutlinedTextField(
                ai.draft,
                { ai.draft = it },
                Modifier.fillMaxWidth().padding(top = 6.dp),
                placeholder = { Text("针对本书提问…") },
                maxLines = 3,
                shape = RoundedCornerShape(13.dp),
                leadingIcon =
                    if (ai.chats.isEmpty() || questions.isEmpty()) null
                    else {
                        {
                            var choosing by remember { mutableStateOf(false) }
                            Box {
                                Action(Icons.Outlined.ChatBubbleOutline, "快捷提问") { choosing = true }
                                DropdownMenu(choosing, { choosing = false }) {
                                    for (q in questions) DropdownMenuItem(
                                        text = { Text(q) },
                                        onClick = {
                                            ai.draft = q
                                            choosing = false
                                        },
                                    )
                                }
                            }
                        }
                    },
                trailingIcon = {
                    IconButton({ submit(false) }, enabled = !ai.running && ai.draft.isNotBlank()) {
                        Icon(Icons.Outlined.ArrowUpward, "发送")
                    }
                },
            )
        else
            Button({ submit(true) }, Modifier.fillMaxWidth(), enabled = !ai.running) {
                Text(
                    if (ai.running) "处理中…"
                    else ai.resumeLabel ?: if (ai.summary == null) "总结全书" else "重新总结"
                )
            }
        Text(
            "OpenCode Go · " + app.get("model").ifEmpty { "尚未设置" },
            Modifier.padding(vertical = 7.dp),
            color = Muted,
            fontSize = 11.sp,
        )
    }
    confirm?.let { sum ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("使用云端阅读助手") },
            text = { Text("提问将发送问题、近期对话与相关原文。总结全书可能分批发送全部可提取文字，并使用 OpenCode Go 额度。只会在你发起任务时发送。") },
            confirmButton = {
                TextButton({
                    app.put("consent", "yes")
                    confirm = null
                    submit(sum)
                }) {
                    Text("继续")
                }
            },
            dismissButton = { TextButton({ confirm = null }) { Text("取消") } },
        )
    }
}
