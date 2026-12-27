package com.codezyu.library

import java.io.File
import java.net.SocketException
import java.net.SocketTimeoutException
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.rules.TemporaryFolder

class ReadingProgressTest {
    @get:Rule val folder = TemporaryFolder()
    private val file
        get() = File(folder.root, "summary-progress.json")

    private val lines = (1..3).map { Passage("第${it}章", "原文$it" + "字".repeat(94), "ch$it") }
    private val prompts = ReadingPrompts(PromptKind.entries.associateWith { it.key })

    private suspend fun summarize(
        contents: List<Passage> = lines,
        budget: Int = 160,
        call: (String) -> String,
    ) = SummaryDraft(file).build("试读", contents, budget, "有文字", false, prompts, {}, { call(it) })

    @Test
    fun interruptionDoesNotResubmitFinishedChapters() = runBlocking {
        val calls = mutableListOf<String>()
        val failure =
            runCatching {
                    summarize { prompt ->
                        calls += prompt
                        if ("原文2" in prompt)
                            throw SocketException("Software caused connection abort")
                        "归纳一"
                    }
                }
                .exceptionOrNull()
        Assert.assertTrue(failure is SocketException)
        Assert.assertEquals("网络连接中断", summaryError(failure as Exception))
        val saved = SummaryDraft(file)
        Assert.assertEquals("继续总结（1/3）", saved.resumeLabel)
        Assert.assertTrue(saved.preview()!!.answer.contains("归纳一"))
        val retry = mutableListOf<String>()
        val result =
            summarize(budget = 2000) { prompt ->
                retry += prompt
                when {
                    "原文2" in prompt -> "归纳二"
                    "原文3" in prompt -> "归纳三"
                    else -> "全书概览"
                }
            }
        Assert.assertEquals(2, calls.size)
        Assert.assertEquals(3, retry.size)
        Assert.assertFalse(retry.any { "原文1" in it })
        Assert.assertEquals(lines, result.refs)
        Assert.assertTrue(listOf("归纳一", "归纳二", "归纳三", "全书概览").all { it in result.answer })
    }

    @Test
    fun interruptedOverviewCallsOnlyOverviewAfterRestart() = runBlocking {
        val failure =
            runCatching {
                    summarize {
                        if (it.startsWith("overview")) throw SocketTimeoutException() else "已经完成"
                    }
                }
                .exceptionOrNull()
        Assert.assertTrue(failure is SocketTimeoutException)
        Assert.assertEquals("继续汇总", SummaryDraft(file).resumeLabel)
        val retry = mutableListOf<String>()
        summarize {
            retry += it
            "全书概览"
        }
        Assert.assertTrue(retry.single().startsWith("overview"))
    }

    @Test
    fun reductionsAreReusedWhenOverviewFails() = runBlocking {
        val n = (0..5).map { Passage("节$it", "文".repeat(960), "p$it") }
        val prompts = mutableListOf<String>()
        val result = runCatching {
            summarize(n, 1100) {
                prompts += it
                when {
                    it.startsWith("section") -> "段".repeat(390)
                    it.startsWith("merge") -> "压缩结果"
                    else -> throw SocketException("Connection aborted")
                }
            }
        }
        Assert.assertTrue(result.isFailure)
        Assert.assertTrue(prompts.count { it.startsWith("merge") } >= 2)
        val retry = mutableListOf<String>()
        summarize(n, 1100) {
            retry += it
            "汇总完成"
        }
        Assert.assertTrue(retry.single().startsWith("overview"))
    }

    @Test
    fun aChangedSourceCannotReuseAnUnrelatedParagraph() = runBlocking {
        runCatching { summarize { if (it.contains("原文3")) throw SocketException() else "完成" } }
        val revised =
            lines.mapIndexed { i, p -> if (i == 1) p.copy(text = "修订" + "新".repeat(94)) else p }
        val retry = mutableListOf<String>()
        summarize(revised) {
            retry += it
            "完成"
        }
        Assert.assertFalse(retry.any { "原文1" in it })
        Assert.assertTrue(retry.any { "修订" in it })
    }

    @Test
    fun aFailedFirstRequestIsNotCountedAsACompletedSegment() = runBlocking {
        runCatching { summarize { throw SocketException() } }
        Assert.assertEquals("继续总结（0/3）", SummaryDraft(file).resumeLabel)
        val calls = mutableListOf<String>()
        summarize {
            calls += it
            "完成"
        }
        Assert.assertEquals(3, calls.count { it.startsWith("section") })
    }

    @Test
    fun centerIsReservedForControlsAndEndsNeverSayATurnSucceeded() {
        Assert.assertEquals(-1, tapStep(.07f))
        Assert.assertEquals(0, tapStep(.23f))
        Assert.assertEquals(0, tapStep(.5f))
        Assert.assertEquals(0, tapStep(.77f))
        Assert.assertEquals(1, tapStep(.94f))
        Assert.assertEquals("上一页", TurnCue(-1, true).label)
        Assert.assertEquals("下一页", TurnCue(1, true).label)
        Assert.assertEquals("已是第一页", TurnCue(-1, false).label)
        Assert.assertEquals("已是最后一页", TurnCue(1, false).label)
    }
}
