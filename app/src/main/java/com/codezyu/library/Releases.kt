package com.codezyu.library

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import org.json.JSONArray

internal const val RELEASES_PAGE = "https://github.com/codezyu/library/releases"
private const val FEED = "https://api.github.com/repos/codezyu/library/releases?per_page=30"

internal data class Version(val major: Int, val minor: Int, val patch: Int) : Comparable<Version> {
    override fun compareTo(other: Version) =
        compareValuesBy(this, other, Version::major, Version::minor, Version::patch)

    override fun toString() = "$major.$minor.$patch"

    companion object {
        private val pattern = Regex("""(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)""")

        fun parse(value: String): Version? {
            val parts = pattern.matchEntire(value)?.destructured ?: return null
            val (a, b, c) = parts
            return Version(
                a.toIntOrNull() ?: return null,
                b.toIntOrNull() ?: return null,
                c.toIntOrNull() ?: return null,
            )
        }
    }
}

internal enum class Route(val label: String, val host: String?) {
    FIRST("加速线路一", "gh-proxy.com"),
    SECOND("加速线路二", "gh-proxy.org"),
    DIRECT("GitHub 直连", null);

    fun url(original: String) = host?.let { "https://$it/$original" } ?: original
}

internal data class ReleaseInfo(
    val version: Version,
    val url: String,
    val size: Long,
    val digest: String,
    val notes: String,
    val preview: Boolean,
) {
    val name
        get() = url.substringAfterLast('/')
}

internal object Releases {
    // /releases/latest excludes the preview builds distributed by this app.
    fun parse(response: String): ReleaseInfo {
        val (version, release) =
            JSONArray(response)
                .objects()
                .mapNotNull { item ->
                    val tag = item.optString("tag_name")
                    if (item.optBoolean("draft") || !tag.startsWith("v")) return@mapNotNull null
                    Version.parse(tag.drop(1))?.let { it to item }
                }
                .maxByOrNull { it.first } ?: throw IOException("未找到已发布的图书馆版本")
        val assets = release.getJSONArray("assets").objects()
        val asset =
            assets.firstOrNull {
                val name = it.optString("name")
                it.optString("state") == "uploaded" &&
                    (name == "Library-$version-debug.apk" || name == "Library-$version.apk")
            } ?: throw IOException("v$version 暂无可下载的 APK")
        val url = "$RELEASES_PAGE/download/v$version/${asset.getString("name")}"
        val digest = asset.optString("digest").lowercase()
        if (
            asset.optString("browser_download_url") != url ||
                asset.optLong("size") <= 0 ||
                !Regex("sha256:[0-9a-f]{64}").matches(digest)
        )
            throw IOException("GitHub 返回的安装包信息不完整")
        val notes =
            release
                .optString("body")
                .replace("\r\n", "\n")
                .substringAfter("## 本版内容\n", "")
                .substringBefore("\n## ")
                .trim()
                .lines()
                .joinToString("\n") { it.replaceFirst(Regex("^- "), "• ") }
        return ReleaseInfo(
            version,
            url,
            asset.getLong("size"),
            digest.substringAfter(':'),
            notes,
            release.optBoolean("prerelease"),
        )
    }

    fun check(): ReleaseInfo =
        read(FEED, null) { input -> parse(input.bufferedReader().readText()) }

    private fun <T> read(url: String, route: Route?, consume: (InputStream) -> T): T {
        var next = URL(url)
        repeat(6) {
            if (
                next.protocol != "https" ||
                    (next.host != "github.com" &&
                        next.host != "api.github.com" &&
                        !next.host.endsWith(".githubusercontent.com") &&
                        next.host != route?.host)
            )
                throw IOException("更新地址不可用")
            val request = next.openConnection() as HttpsURLConnection
            try {
                request.instanceFollowRedirects = false
                request.useCaches = false
                request.connectTimeout = 8000
                request.readTimeout = if (route == Route.DIRECT) 30000 else 15000
                request.setRequestProperty("User-Agent", "Library-Android")
                if (route == null)
                    request.setRequestProperty("Accept", "application/vnd.github+json")
                when (val status = request.responseCode) {
                    200 -> return request.inputStream.use(consume)
                    301,
                    302,
                    303,
                    307,
                    308 ->
                        next =
                            URL(
                                next,
                                request.getHeaderField("Location") ?: throw IOException("下载地址已失效"),
                            )
                    403,
                    429 -> throw IOException("请求受限，请稍后重试")
                    else -> throw IOException("更新服务返回 HTTP $status")
                }
            } finally {
                request.disconnect()
            }
        }
        throw IOException("下载链接跳转过多")
    }

    fun matches(file: File, release: ReleaseInfo): Boolean {
        if (!file.isFile || file.length() != release.size) return false
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                hash.update(buffer, 0, n)
            }
        }
        return hash.digest().joinToString("") { "%02x".format(it) } == release.digest
    }

    fun download(
        release: ReleaseInfo,
        dir: File,
        accelerated: Boolean,
        progress: (Route, Int) -> Unit,
    ): File =
        fetch(release, dir, accelerated, progress) { route, file, report ->
            read(route.url(release.url), route) { input ->
                file.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var copied = 0L
                    var percent = 0
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        copied += n
                        if (copied > release.size) throw IOException("安装包大小不符")
                        output.write(buffer, 0, n)
                        val step = (copied * 100 / release.size).toInt()
                        if (percent != step) {
                            percent = step
                            report(step)
                        }
                    }
                }
            }
        }

    internal fun fetch(
        release: ReleaseInfo,
        dir: File,
        accelerated: Boolean,
        progress: (Route, Int) -> Unit,
        transfer: (Route, File, (Int) -> Unit) -> Unit,
    ): File {
        val routes = if (accelerated) Route.entries else listOf(Route.DIRECT)
        dir.mkdirs()
        val dest = File(dir, release.name)
        for (route in routes) {
            val temp = File.createTempFile("library-", ".part", dir)
            try {
                progress(route, 0)
                transfer(route, temp) { progress(route, it) }
                if (!matches(temp, release)) throw IOException("安装包校验失败")
                if (!temp.renameTo(dest)) throw IOException("无法保存安装包")
                return dest
            } catch (e: IOException) {
                if (route == Route.DIRECT) throw e
            } finally {
                temp.delete()
            }
        }
        error("没有可用的下载线路")
    }
}
