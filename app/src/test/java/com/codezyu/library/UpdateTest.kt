package com.codezyu.library

import java.io.File
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpdateTest {
    @get:Rule val folder = TemporaryFolder()

    // The SHA-256 of "abc".
    private val sha = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

    private fun release(version: String = "0.1.2", preview: Boolean = true): JSONObject {
        val name = "Library-$version-debug.apk"
        val asset =
            JSONObject()
                .put("name", name)
                .put("state", "uploaded")
                .put("browser_download_url", "$RELEASES_PAGE/download/v$version/$name")
                .put("size", 3)
                .put("digest", "sha256:$sha")
        return JSONObject()
            .put("tag_name", "v$version")
            .put("draft", false)
            .put("prerelease", preview)
            .put(
                "body",
                "[下载](https://example.org/not-an-apk)\r\n## 本版内容\r\n\r\n- 支持更新\r\n\r\n## 校验\nxxx",
            )
            .put("assets", JSONArray().put(JSONObject().put("name", "$name.sha256")).put(asset))
    }

    private fun parse(vararg all: JSONObject) = Releases.parse(JSONArray(all.toList()).toString())

    @Test
    fun recognizesPublicPreviewsAndIgnoresDraftsAndUnrelatedTags() {
        val newest =
            parse(
                release("0.1.9", false),
                release("1.0.0").put("draft", true),
                release("0.1.10"),
                release("0.1.11-test"),
                release("0.1.1"),
            )
        assertEquals(Version(0, 1, 10), newest.version)
        assertTrue(newest.preview)
        assertEquals("• 支持更新", newest.notes)
        assertEquals(
            "https://github.com/codezyu/library/releases/download/v0.1.10/Library-0.1.10-debug.apk",
            newest.url,
        )
        assertEquals("https://gh-proxy.com/" + newest.url, Route.FIRST.url(newest.url))
        assertEquals("https://gh-proxy.org/" + newest.url, Route.SECOND.url(newest.url))
        assertEquals(newest.url, Route.DIRECT.url(newest.url))
    }

    @Test
    fun onlyOffersANewerVersion() {
        assertFalse(UpdateStatus(parse(release(BuildConfig.VERSION_NAME))).newer)
        assertFalse(UpdateStatus(parse(release("0.1.0"))).newer)
        assertTrue(UpdateStatus(parse(release("10.0.0", false))).newer)
        assertNull(Version.parse("0.1"))
    }

    @Test
    fun rejectsIncompleteOrMismatchedAssets() {
        for ((key, value) in
            listOf(
                "state" to "new",
                "size" to 0,
                "digest" to "sha256:abc",
                "name" to "Wrong.apk",
                "browser_download_url" to "https://example.org/not-an-apk",
            )) {
            val bad = release()
            bad.getJSONArray("assets").getJSONObject(1).put(key, value)
            assertThrows(IOException::class.java) { parse(bad) }
        }
    }

    @Test
    fun firstWorkingMirrorStopsFallback() {
        val seen = mutableListOf<Route>()
        val apk =
            Releases.fetch(parse(release()), folder.root, true, { _, _ -> }) { route, file, _ ->
                seen += route
                file.writeText(if (route == Route.FIRST) "bad" else "abc")
            }
        assertEquals(listOf(Route.FIRST, Route.SECOND), seen)
        assertEquals("abc", apk.readText())
        assertEquals(listOf(apk), folder.root.listFiles()!!.toList())
    }

    @Test
    fun timeoutAndTruncationFallBackToGitHub() {
        val routes = mutableListOf<Route>()
        val apk =
            Releases.fetch(
                parse(release()),
                folder.root,
                true,
                { r, p -> if (p == 0) routes += r },
            ) { route, file, _ ->
                when (route) {
                    Route.FIRST -> throw java.net.SocketTimeoutException("timeout")
                    Route.SECOND -> file.writeText("ab")
                    Route.DIRECT -> file.writeText("abc")
                }
            }
        assertEquals(listOf(Route.FIRST, Route.SECOND, Route.DIRECT), routes)
        assertTrue(Releases.matches(apk, parse(release())))
        apk.writeText("xyz")
        assertFalse(Releases.matches(apk, parse(release())))
    }

    @Test
    fun directModeNeverSendsRequestsToMirrors() {
        val seen = mutableListOf<Route>()
        val info = parse(release())
        val old = File(folder.root, info.name).apply { writeText("abc") }
        assertThrows(IOException::class.java) {
            Releases.fetch(info, folder.root, false, { _, _ -> }) { route, file, _ ->
                seen += route
                file.writeText("xyz")
            }
        }
        assertEquals(listOf(Route.DIRECT), seen)
        assertEquals(listOf(old), folder.root.listFiles()!!.toList())
        assertEquals("abc", old.readText())
    }
}
