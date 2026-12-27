package com.codezyu.library

import java.io.File
import java.net.SocketException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PromptsTest {
    @get:Rule val folder = TemporaryFolder()
    private val prompts = ReadingPrompts(PromptKind.entries.associateWith { "设置 ${it.key}" })

    @Test
    fun editingQuickQuestionsIgnoresEmptyLinesAndKeepsOthersIntact() {
        val edited = prompts.edited(PromptKind.QUICK, "  主旨？ \n\n 作者如何解释？\n")
        assertEquals(listOf("主旨？", "作者如何解释？"), edited.questions)
        assertEquals("设置 quick", prompts[PromptKind.QUICK])
        assertEquals(prompts[PromptKind.SYSTEM], edited[PromptKind.SYSTEM])
        assertTrue(edited.edited(PromptKind.QUICK, "").questions.isEmpty())
    }

    @Test
    fun modelReceivesTheCustomInstructionsAlongWithTheBookData() {
        val user =
            prompts
                .edited(PromptKind.QUESTION, "只答一句。\n保留编号。")
                .question("试读", "上一轮", "[1] 书中原文", "谁？")
        val actual = ReadingRequest("系统指令", user).messages()
        assertEquals(2, actual.length())
        assertEquals("系统指令", actual.getJSONObject(0).getString("content"))
        assertEquals("system", actual.getJSONObject(0).getString("role"))
        assertEquals("user", actual.getJSONObject(1).getString("role"))
        assertEquals(user, actual.getJSONObject(1).getString("content"))
        assertTrue(user.startsWith("只答一句。\n保留编号。"))
        assertTrue(listOf("试读", "上一轮", "[1] 书中原文", "谁？").all { it in user })
    }

    @Test
    fun blankMeansNoExtraInstructions() {
        val edited = prompts.edited(PromptKind.QUESTION, "")
        val body = edited.question("书名", "", "[1] 原文", "问题")
        assertEquals("书名：《书名》\n本次原文：\n[1] 原文\n问题：问题", body)
        val messages = ReadingRequest("", body).messages()
        assertEquals(1, messages.length())
        assertEquals("user", messages.getJSONObject(0).getString("role"))
    }

    @Test
    fun onlyPendingStagesReadNewPromptsOnResume() = runBlocking {
        val f = File(folder.root, "summary-progress.json")
        val lines = List(4) { Passage("章节$it", "字".repeat(870), "$it") }
        val first = mutableListOf<String>()
        val failed = runCatching {
            SummaryDraft(f).build("汇总测试", lines, 1024, "", false, prompts, {}) {
                first += it
                if (it.startsWith("设置 merge")) throw SocketException()
                "归纳".repeat(165)
            }
        }
        assertTrue(failed.exceptionOrNull() is SocketException)
        assertEquals(4, first.count { it.startsWith("设置 section") })
        val second = mutableListOf<String>()
        val revised =
            prompts.edited(PromptKind.MERGE, "合并这些材料").edited(PromptKind.OVERVIEW, "按主题汇总")
        SummaryDraft(f).build("汇总测试", lines, 1024, "", false, revised, {}) {
            second += it
            "新结果"
        }
        assertEquals(2, second.size)
        assertTrue(second.first().startsWith("合并这些材料"))
        assertTrue(second.last().startsWith("按主题汇总"))
        assertTrue(second.last().contains("汇总测试"))
    }
}
