package com.codezyu.library

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LibraryTest {
    private val lines = (0 until 8).map { Passage("第${it}章", "河岸".repeat(33), "$it") }

    @Test
    fun splittingPreservesSourceOrderAndCoverage() {
        val groups = splitPassages(lines, 170)
        assertTrue(groups.size > 1)
        assertEquals(lines, groups.flatten())
        assertTrue(groups.all { it.isNotEmpty() })
    }

    @Test
    fun referenceNumbersAreValidatedAndStable() {
        assertEquals(listOf(2, 1), cited("[2][1][2][0][99][999999999999]", lines))
        assertTrue(cited("未见证据", lines).isEmpty())
    }

    @Test
    fun historyRoundTripPreservesLocations() {
        val q = Exchange("书名", "见[1]", lines, "8 段")
        assertEquals(q, Exchange.read(JSONObject(q.json().toString())))
    }

    @Test
    fun twoEditionsKeepTheirOwnState() {
        val a = Book("a", "河岸", "林舟", "epub", opened = 120, progress = 70)
        val b = a.copy(id = "b", ext = "pdf", progress = 22)
        assertNotEquals(a.id, b.id)
        assertEquals(a, Book.read(a.json()))
        assertEquals(22, Book.read(b.json()).progress)
    }

    @Test
    fun versionsCanGroupWithoutSharingAnId() {
        fun remote(i: Int, author: String) =
            RemoteBook(
                JSONObject()
                    .put("title", "河岸")
                    .put("id", i)
                    .put("author", author)
                    .put("hash", "x")
                    .put("extension", "EPUB")
            )
        assertEquals(remote(1, "林").group, remote(2, "林").group)
        assertNotEquals(remote(1, "林").ref, remote(2, "林").ref)
        assertNotEquals(remote(1, "林").group, remote(2, "王").group)
        assertNotEquals(remote(1, "").group, remote(2, "").group)
    }

    @Test
    fun searchPayloadUsesSingleEncoding() {
        assertEquals("message=a%2Bb+%26+c", form(mapOf("message" to "a+b & c")))
        val state =
            SearchState().apply {
                q = "河岸"
                format = 1
                exact = true
                from = "1998"
            }
        val data = state.fields(2)
        assertEquals("epub", data["extensions[]"])
        assertEquals("2", data["page"])
        assertEquals("1", data["e"])
        assertFalse(data.containsKey("languages[]"))
    }
}
