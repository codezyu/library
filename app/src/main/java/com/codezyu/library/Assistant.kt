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

private fun numbered(lines: List<Passage>) =
    lines.mapIndexed { i, p -> "[${i+1}] ${p.label} ${p.text}" }.joinToString("\n")

private fun range(lines: List<Passage>) =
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
    private val completion: ((String) -> String)? = null,
) {
    private val dir = File(app.filesDir, "assistant/${book.id}").apply { mkdirs() }
    private val history = File(dir, "chat.json")
    private val digest = File(dir, "summary.json")
    private val session =
        app.get("session:${book.id}").ifBlank {
            UUID.randomUUID().toString().also { app.put("session:${book.id}", it) }
        }
    var tab by mutableIntStateOf(0)
    var draft by mutableStateOf("")
    var status by mutableStateOf("")
    var running by mutableStateOf(false)
    var chats by
        mutableStateOf(
            if (history.exists()) JSONArray(history.readText()).objects().map(Exchange::read)
            else emptyList()
        )
    var summary by
        mutableStateOf(if (digest.exists()) Exchange.read(JSONObject(digest.readText())) else null)
    private var source: SourceText? = null
    val configured
        get() = app.get("model").isNotBlank() && app.secret("go").isNotBlank()

    suspend fun start(summarize: Boolean) {
        if (running) return
        running = true
        status = "正在提取本书文字…"
        val question = draft.trim()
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
                    val batches = splitPassages(lines, budget)
                    suspend fun call(prompt: String): String {
                        currentCoroutineContext().ensureActive()
                        return completion?.invoke(prompt) ?: go.complete(prompt, effort)
                    }
                    if (summarize) {
                        val partial = mutableListOf<String>()
                        val skipped = mutableListOf<String>()
                        val refs = mutableListOf<Passage>()
                        for ((i, batch) in batches.withIndex()) {
                            withContext(Dispatchers.Main) {
                                status = "正在归纳 ${i+1} / ${batches.size} 段"
                            }
                            try {
                                val text =
                                    call(
                                        "请逐章归纳下列书中片段，保留章节名称与关键细节，整段不超过 400 字，不输出引用编号。\n" +
                                            numbered(batch)
                                    )
                                partial += "${range(batch)}\n$text"
                                refs += batch.distinctBy { it.label }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                skipped += range(batch)
                                if (
                                    batches.size == 1 ||
                                        i == 0 && e.message?.contains("401") == true
                                )
                                    throw e
                            }
                        }
                        check(partial.isNotEmpty()) { "所有分段均未生成摘要，请检查模型配置及用量" }
                        withContext(Dispatchers.Main) { status = "正在汇总全书…" }
                        var notes = partial.joinToString("\n")
                        while (notes.length > budget) {
                            val next =
                                notes
                                    .chunked(budget)
                                    .map { call("压缩为不超过 350 字的要点，保留原文线索：\n$it") }
                                    .joinToString("\n")
                            check(next.length < notes.length) { "当前模型无法压缩摘要" }
                            notes = next
                        }
                        val incomplete = skipped.isNotEmpty() || data.missing.isNotEmpty()
                        val overview =
                            call("为《${book.title}》撰写概览和核心要点，限以下资料，不补充未覆盖章节。纯文本，不要编号引用。\n$notes")
                        if (skipped.isNotEmpty()) coverage += "\n生成失败：${skipped.joinToString("、")}"
                        Exchange(
                            if (incomplete) "部分摘要" else "全书摘要",
                            overview + "\n\n分章摘要\n\n" + partial.joinToString("\n\n"),
                            refs.distinctBy { it.place },
                            coverage,
                        )
                    } else {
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
                            call(
                                "本书《${book.title}》。仅依据以下原文回答。每个有依据的结论后写单个原文编号，如 [1]。找不到依据就明确说明。不要使用历史回答的编号。\n近期对话：$context\n本次原文：\n${numbered(chosen)}\n问题：$question"
                            )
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
                withContext(Dispatchers.IO) { digest.writeText(result.json().toString()) }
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
            status = e.message ?: "服务请求失败"
        } finally {
            running = false
        }
    }
}

@Composable
fun Assistant(r: Reading, wide: Boolean, modifier: Modifier) {
    val ai = r.ai
    val app = r.app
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
        app.scope.launch { ai.start(sum) }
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
            Icon(Icons.Outlined.AutoAwesome, null, tint = Red, modifier = Modifier.size(21.dp))
            Text(
                "AI 阅读助手",
                Modifier.weight(1f).padding(start = 8.dp),
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            if (!wide)
                Action(
                    if (r.full) Icons.Outlined.FullscreenExit else Icons.Outlined.Fullscreen,
                    "展开或收起",
                ) {
                    r.full = !r.full
                }
            Action(Icons.Outlined.Close, "关闭") { r.assistant = false }
        }
        Choices(listOf("问这本书", "全书摘要"), ai.tab) { ai.tab = it }
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(list),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val entries = if (ai.tab == 0) ai.chats else listOfNotNull(ai.summary)
            if (entries.isEmpty()) {
                Text(
                    r.book.title,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    modifier = Modifier.padding(top = 18.dp),
                )
                Text(
                    if (ai.tab == 0) "从本书原文中查找依据，点击出处返回对应段落。" else "归纳全书概览、核心要点和分章摘要。",
                    color = Muted,
                )
                if (ai.tab == 0)
                    for (q in listOf("全书的核心观点是什么？", "作者在结尾如何回应开篇？")) {
                        Text(
                            q,
                            Modifier.clickable { ai.draft = q }.padding(vertical = 6.dp),
                            color = Red,
                        )
                    }
            }
            for (entry in entries) {
                Text(
                    entry.question,
                    Modifier.align(Alignment.End)
                        .background(Buff, RoundedCornerShape(10.dp))
                        .padding(11.dp),
                )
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
                                                    color = Red,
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
                Text(links, fontSize = 15.sp, lineHeight = 26.sp)
                for ((i, p) in entry.refs.withIndex()) {
                    Text(
                        "${i+1}　${p.label}  ›",
                        Modifier.fillMaxWidth().clickable { visit(p) }.padding(vertical = 4.dp),
                        color = Red,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(entry.coverage, fontSize = 12.sp, color = Muted)
                HorizontalDivider()
            }
        }
        if (ai.running) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (ai.status.isNotEmpty()) Text(ai.status, fontSize = 13.sp, color = Red, maxLines = 4)
        if (ai.tab == 0)
            OutlinedTextField(
                ai.draft,
                { ai.draft = it },
                Modifier.fillMaxWidth().padding(top = 6.dp),
                placeholder = { Text("针对本书提问…") },
                maxLines = 3,
                trailingIcon = {
                    IconButton({ submit(false) }, enabled = !ai.running && ai.draft.isNotBlank()) {
                        Icon(Icons.Outlined.ArrowUpward, "发送")
                    }
                },
            )
        else
            Button({ submit(true) }, Modifier.fillMaxWidth(), enabled = !ai.running) {
                Text(if (ai.summary == null) "总结全书" else "重新总结")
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
