package com.codezyu.library

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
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
                    requests += prompt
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
}
