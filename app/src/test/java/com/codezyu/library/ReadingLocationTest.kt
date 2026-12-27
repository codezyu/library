package com.codezyu.library

import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingLocationTest {
    private val novel = Book("a", "河岸来信", "林舟", "epub")

    @Test
    fun reflowableShelfUsesTheSavedChapterRatherThanAPageNumber() {
        val locator = """{"href":"part3.xhtml","title":"渡口的清晨","locations":{"position":5}}"""
        assertEquals("渡口的清晨", readingLocation(novel, locator))
    }

    @Test
    fun missingChapterOrRepeatedBookTitleFallsBackToProgress() {
        for (place in listOf("", "{}", """{"title":null}""", """{"title":"河岸来信"}""")) {
            assertEquals("", readingLocation(novel, place))
        }
    }

    @Test
    fun pdfPageNumbersStartAtOne() {
        val pdf = novel.copy(ext = "pdf")
        assertEquals("第 1 页", readingLocation(pdf, "0"))
        assertEquals("第 12 页", readingLocation(pdf, "11"))
        assertEquals("", readingLocation(pdf, ""))
    }
}
