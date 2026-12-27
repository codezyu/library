package com.codezyu.library

import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.SocketException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.*
import org.junit.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfflineReadingTest {
    private val app
        get() =
            InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
                as LibraryApp

    private fun sample(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun entry(name: String, data: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data.toByteArray())
                zip.closeEntry()
            }
            entry("mimetype", "application/epub+zip")
            entry(
                "META-INF/container.xml",
                """<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container" version="1.0">
                <rootfiles><rootfile full-path="package.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
            )
            entry(
                "package.opf",
                """<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">
                <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:title>离线验证</dc:title><dc:identifier id="id">urn:uuid:${UUID.randomUUID()}</dc:identifier>
                    <dc:language>zh</dc:language><meta property="dcterms:modified">2026-10-01T00:00:00Z</meta>
                </metadata>
                <manifest><item id="a" href="a.xhtml" media-type="application/xhtml+xml"/>
                <item id="b" href="b.xhtml" media-type="application/xhtml+xml"/></manifest>
                <spine><itemref idref="a"/><itemref idref="b"/></spine></package>""",
            )
            entry(
                "a.xhtml",
                """<html xmlns="http://www.w3.org/1999/xhtml"><head><title>第一章</title></head><body><p>渡口有一条船。</p></body></html>""",
            )
            entry(
                "b.xhtml",
                """<html xmlns="http://www.w3.org/1999/xhtml"><head><title>第二章</title></head><body><p>有人撑着红伞。</p></body></html>""",
            )
        }
        return out.toByteArray()
    }

    @Test
    fun rustRetrievalKeepsSourceIndices() {
        Assert.assertArrayEquals(intArrayOf(1), Retrieval.rank("红伞", "河岸\u001e红伞\u001e旧信封", 3))
    }

    @Test
    fun backgroundSummaryResumesOnlyOverviewAfterConnectionAbort() = runBlocking {
        val book = app.library.ingest(sample().inputStream(), "background.epub")
        val started = CountDownLatch(1)
        val background = CountDownLatch(1)
        val requests = mutableListOf<String>()
        val ai =
            ReadingAI(app, book) { prompt ->
                requests += prompt.user
                if (requests.size == 1) {
                    started.countDown()
                    check(background.await(25, TimeUnit.SECONDS))
                    "已在后台归纳原文"
                } else throw SocketException("Software caused connection abort")
            }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { SummaryService.begin(app, ai) }
                Assert.assertTrue("未开始归纳", started.await(25, TimeUnit.SECONDS))
                scenario.onActivity { Assert.assertSame(ai, Reading(app, book, "phone").ai) }
                scenario.moveToState(Lifecycle.State.CREATED)
                background.countDown()
                withTimeout(25000) {
                    while (withContext(Dispatchers.Main) { book.id in app.summaries }) delay(80)
                }
                Assert.assertTrue(ai.status, ai.status.contains("网络连接中断"))
                Assert.assertEquals(2, requests.size)
            }
            val retry = mutableListOf<String>()
            val reopened =
                ReadingAI(app, book) { prompt ->
                    retry += prompt.user
                    "恢复完成"
                }
            Assert.assertEquals("继续汇总", reopened.resumeLabel)
            Assert.assertTrue(reopened.summary!!.answer.contains("已在后台归纳原文"))
            reopened.start(true)
            Assert.assertTrue(retry.single().contains("已在后台归纳原文"))
            Assert.assertNull(reopened.resumeLabel)
            val finished = ReadingAI(app, book)
            Assert.assertNull(finished.resumeLabel)
            Assert.assertTrue(finished.summary!!.answer.contains("恢复完成"))
        } finally {
            background.countDown()
            app.file(book).delete()
            val folder = File(app.filesDir, "assistant/${book.id}")
            File(folder, "summary.json").delete()
            File(folder, "summary-progress.json").delete()
            folder.delete()
        }
    }

    @Test
    fun epubExtractionCitationsAndHistory() = runBlocking {
        val data = sample()
        val book = app.library.ingest(data.inputStream(), "sample.epub")
        try {
            Assert.assertEquals("离线验证", book.title)
            Assert.assertEquals(book.id, app.library.ingest(data.inputStream(), "copy.epub").id)
            val text = app.extract(book)
            Assert.assertEquals(2, text.sections)
            Assert.assertTrue(text.missing.toString(), text.missing.isEmpty())
            val requests = mutableListOf<String>()
            val ai =
                ReadingAI(app, book) { prompt ->
                    requests += prompt.user
                    "有人撑伞。[2] 无效编号[999]"
                }
            ai.draft = "第二章有什么？"
            ai.start(false)
            Assert.assertEquals(ai.status, 1, ai.chats.size)
            val answer = ai.chats.single()
            Assert.assertTrue(answer.answer.contains("[1]"))
            Assert.assertFalse(answer.answer.contains("[999]"))
            Assert.assertTrue(
                answer.refs.single().place.locator()!!.href.toString().endsWith("b.xhtml")
            )
            ai.start(true)
            Assert.assertTrue(requests.any { it.contains("渡口") && it.contains("红伞") })
            val reopened = ReadingAI(app, book)
            Assert.assertEquals(answer, reopened.chats.single())
            Assert.assertEquals("全书摘要", reopened.summary?.question)
        } finally {
            app.file(book).delete()
            val folder = java.io.File(app.filesDir, "assistant/${book.id}")
            java.io.File(folder, "chat.json").delete()
            java.io.File(folder, "summary.json").delete()
            folder.delete()
        }
    }

    @Test
    fun promptEditsReachRequestsWithoutChangingAnActiveRun() = runBlocking {
        val book = app.library.ingest(sample().inputStream(), "editing.epub")
        val saved = app.prompts.value
        val custom = ReadingPrompts(PromptKind.entries.associateWith { "我的指令 " + it.key })
        val requests = mutableListOf<ReadingRequest>()
        try {
            val ai =
                ReadingAI(app, book) { request ->
                    requests += request
                    if (requests.size == 2) {
                        app.prompts.save(
                            custom.edited(PromptKind.SYSTEM, "").edited(PromptKind.OVERVIEW, "新汇总")
                        )
                    }
                    "示例回答"
                }
            app.prompts.save(custom)
            Assert.assertEquals(custom, PromptStore(app).value)
            ai.draft = "伞是什么颜色？"
            ai.start(false)
            ai.start(true)
            Assert.assertEquals(ai.status, 3, requests.size)
            Assert.assertTrue(requests.all { it.system == "我的指令 system" })
            Assert.assertTrue(requests[0].user.startsWith("我的指令 question"))
            Assert.assertTrue(requests[0].user.contains("伞是什么颜色？"))
            Assert.assertTrue(requests[0].user.contains("[2]"))
            Assert.assertTrue(requests[1].user.startsWith("我的指令 section"))
            Assert.assertTrue(requests[2].user.startsWith("我的指令 overview"))
            Assert.assertEquals("", PromptStore(app).value[PromptKind.SYSTEM])
            ai.start(true)
            Assert.assertTrue(requests.last().user.startsWith("新汇总"))
            Assert.assertEquals(1, requests.last().messages().length())
        } finally {
            app.prompts.save(saved)
            app.file(book).delete()
            val folder = File(app.filesDir, "assistant/${book.id}")
            for (file in listOf("summary.json", "summary-progress.json", "chat.json")) File(
                    folder,
                    file,
                )
                .delete()
            folder.delete()
        }
    }
}
