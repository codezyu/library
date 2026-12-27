package com.codezyu.library

import java.io.File
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

// Only advance the checkpoint after a complete model reply. The directory is specific
// to the imported file, so two translations of the same title never share results.
internal fun File.writeSummary(value: JSONObject) {
    val temp = File(parentFile, "$name.tmp")
    temp.writeText(value.toString())
    Files.move(
        temp.toPath(),
        toPath(),
        StandardCopyOption.ATOMIC_MOVE,
        StandardCopyOption.REPLACE_EXISTING,
    )
}

internal fun summaryError(e: Exception): String =
    when (e) {
        is SocketTimeoutException -> "连接超时"
        is SocketException,
        is UnknownHostException -> "网络连接中断"
        else -> e.message ?: "总结失败"
    }

internal class SummaryDraft(private val file: File) {
    private val saved = if (file.isFile) JSONObject(file.readText()) else JSONObject()
    private val parts = saved.optJSONArray("parts") ?: JSONArray()
    private val reductions = saved.optJSONObject("reductions") ?: JSONObject()
    private val count
        get() = saved.optInt("count")

    private val complete
        get() = parts.length()

    val resumeLabel
        get() =
            when {
                !file.isFile -> null
                complete == count -> "继续汇总"
                else -> "继续总结（$complete/$count）"
            }

    fun preview(): Exchange? {
        if (!file.isFile) return null
        val remaining = if (complete == count) "等待汇总全书" else "待归纳：第 ${complete+1} 至 $count 段"
        return Exchange(
            "部分摘要",
            listOf("已保存 $complete / $count 段归纳，$remaining。", notes()).joinToString("\n\n").trim(),
            emptyList(),
            saved.optString("coverage"),
        )
    }

    private fun notes() = parts.objects().joinToString("\n\n") { it.getString("note") }

    private fun persist() {
        file.writeSummary(saved.put("parts", parts).put("reductions", reductions))
    }

    suspend fun build(
        title: String,
        lines: List<Passage>,
        budget: Int,
        coverage: String,
        missing: Boolean,
        prompts: ReadingPrompts,
        progress: suspend (String) -> Unit,
        call: suspend (String) -> String,
    ): Exchange {
        // Keep the original section boundaries on retry, even after reopening the book.
        val sectionSize = saved.optInt("budget", budget)
        val batches = splitPassages(lines, sectionSize)
        val texts = batches.map(::numbered)
        // A changed or newly extractable chapter must not inherit another chapter's summary.
        val keys = texts.map { key(it) }
        while (complete > batches.size) parts.remove(complete - 1)
        for (i in 0 until complete) {
            if (parts.getJSONObject(i).getString("key") != keys[i]) {
                while (complete > i) parts.remove(complete - 1)
                break
            }
        }
        saved.put("budget", sectionSize).put("count", batches.size).put("coverage", coverage)
        persist()
        for (i in complete until count) {
            currentCoroutineContext().ensureActive()
            progress("正在归纳 ${i+1} / $count 段 · 已保存 $complete 段")
            val text = call(prompts.withMaterial(PromptKind.SECTION, texts[i]))
            check(text.isNotBlank()) { "未返回归纳内容" }
            parts.put(JSONObject().put("key", keys[i]).put("note", "${range(batches[i])}\n$text"))
            persist()
        }
        val chapters = notes()
        var input = chapters
        while (input.length > budget) {
            val pieces = input.chunked(budget)
            input =
                pieces
                    .mapIndexed { i, part ->
                        if (i == pieces.lastIndex && part.length <= 350) return@mapIndexed part
                        val id = key(part)
                        if (reductions.has(id)) return@mapIndexed reductions.getString(id)
                        progress("正在合并 ${i+1} / ${pieces.size} 组 · 已保存 $count 段")
                        val short = call(prompts.withMaterial(PromptKind.MERGE, part))
                        // Leave room for the separator so every merge pass reduces the input.
                        check(short.isNotBlank() && short.length + 1 < part.length) { "当前模型未能压缩摘要" }
                        reductions.put(id, short)
                        persist()
                        short
                    }
                    .joinToString("\n")
        }
        progress("正在汇总全书 · 已保存 $count 段")
        val overview = call(prompts.withMaterial(PromptKind.OVERVIEW, "书名：《$title》\n$input"))
        check(overview.isNotBlank()) { "未返回汇总内容" }
        return Exchange(
            if (missing) "部分摘要" else "全书摘要",
            overview + "\n\n分章摘要\n\n" + chapters,
            batches.flatMap { it.distinctBy(Passage::label) }.distinctBy(Passage::place),
            coverage,
        )
    }

    private fun key(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") {
            "%02x".format(it)
        }
}
