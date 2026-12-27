package com.codezyu.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

enum class PromptKind(val key: String, val label: String, val initial: Int, val hint: String) {
    QUICK("quick", "快捷提问", R.string.prompt_quick, "每行一个问题。点选后会填入输入框，仍可修改。清空可隐藏快捷提问。"),
    SYSTEM("system", "系统提示", R.string.prompt_system, "对所有问答和总结生效。留空时不发送系统消息。"),
    QUESTION(
        "question",
        "书籍问答",
        R.string.prompt_question,
        "自动附上书名、近期对话、带编号的原文和问题。需要跳转出处时，请让模型保留 [1] 这样的引用编号。",
    ),
    SECTION("section", "分段归纳", R.string.prompt_section, "每次附上一段书中原文。可以指定希望保留的信息和归纳方式。"),
    MERGE("merge", "中间合并", R.string.prompt_merge, "长书的归纳内容超出模型容量时使用。自动附上待合并的摘要，结果需要比输入更短。"),
    OVERVIEW("overview", "全书汇总", R.string.prompt_overview, "自动附上书名和归纳结果。可指定摘要结构、语言和详略。"),
}

data class ReadingPrompts(private val values: Map<PromptKind, String>) {
    operator fun get(kind: PromptKind): String = values.getValue(kind)

    fun edited(kind: PromptKind, text: String) = ReadingPrompts(values + (kind to text))

    val questions: List<String>
        get() =
            this[PromptKind.QUICK]
                .lineSequence()
                .map(String::trim)
                .filter(String::isNotEmpty)
                .toList()

    // Only book data is appended. No extra instruction is injected after the user's text.
    fun withMaterial(kind: PromptKind, material: String): String =
        listOf(this[kind], material).filterNot(String::isBlank).joinToString("\n\n")

    fun question(title: String, history: String, source: String, question: String) =
        withMaterial(
            PromptKind.QUESTION,
            buildString {
                appendLine("书名：《$title》")
                if (history.isNotBlank()) appendLine("近期对话：$history")
                appendLine("本次原文：")
                appendLine(source)
                append("问题：$question")
            },
        )
}

class PromptStore(private val app: LibraryApp) {
    var value by
        mutableStateOf(
            ReadingPrompts(
                PromptKind.entries.associateWith { kind ->
                    app.get("prompt.${kind.key}", app.getString(kind.initial))
                }
            )
        )
        private set

    fun save(edited: ReadingPrompts) {
        val editor = app.prefs.edit()
        for (kind in PromptKind.entries) editor.putString("prompt.${kind.key}", edited[kind])
        editor.apply()
        value = edited
    }
}

data class ReadingRequest(val system: String, val user: String) {
    fun messages(): JSONArray =
        JSONArray().apply {
            if (system.isNotBlank()) put(JSONObject().put("role", "system").put("content", system))
            put(JSONObject().put("role", "user").put("content", user))
        }
}
