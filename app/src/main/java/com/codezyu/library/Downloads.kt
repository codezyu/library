package com.codezyu.library

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.unit.sp
import androidx.documentfile.provider.DocumentFile
import androidx.work.*
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.*
import org.json.*

private fun LibraryApp.downloadList() = JSONArray(get("transfers", "[]")).objects()

private fun LibraryApp.storeJob(job: JSONObject) {
    put(
        "transfers",
        JSONArray(
                listOf(job) +
                    downloadList().filterNot { it.getString("key") == job.getString("key") }
            )
            .toString(),
    )
}

private fun LibraryApp.schedule(job: JSONObject) {
    val key = job.getString("key")
    job.put("state", "排队中")
    storeJob(job)
    val req = OneTimeWorkRequestBuilder<BookWorker>().setInputData(workDataOf("key" to key)).build()
    WorkManager.getInstance(this).enqueueUniqueWork(key, ExistingWorkPolicy.REPLACE, req)
}

fun LibraryApp.queue(b: RemoteBook, kindle: Boolean, sourceHost: String) {
    val key = "book-${Uri.encode(b.ref)}"
    val existing = downloadList().find { it.optString("key") == key }
    if (existing?.optString("state") in listOf("排队中", "下载中")) {
        notice = "正在下载"
        return
    }
    val job =
        JSONObject()
            .put("key", key)
            .put("host", sourceHost)
            .put("ref", b.ref)
            .put("account", account(sourceHost)?.ref.orEmpty())
            .put("title", b.title)
            .put("ext", b.ext)
            .put("send", kindle)
            .put("keep", !kindle || get("keep", "1") == "1")
    schedule(job)
    notice = "已加入下载任务"
}

class BookWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    private val app = ctx.applicationContext as LibraryApp
    private val key = inputData.getString("key")!!

    private suspend fun state(s: String, detail: String = "") =
        withContext(Dispatchers.Main) {
            val current = app.downloadList().find { it.getString("key") == key }
            if (current != null && current.optString("state") !in listOf("暂停", "已取消"))
                app.storeJob(current.put("state", s).put("detail", detail))
        }

    override suspend fun doWork(): Result =
        withContext(Dispatchers.IO) {
            val job =
                app.downloadList().find { it.getString("key") == key }
                    ?: return@withContext Result.failure()
            val ref = job.getString("ref")
            val title = job.getString("title")
            val ext = job.getString("ext")
            val tmp = File(app.cacheDir, "$key.part")
            val host = job.getString("host")
            try {
                state("下载中", "获取文件链接…")
                val user = app.accounts().find { it.ref == job.optString("account") }
                val file = eapi(host, "book/$ref/file", user).getJSONObject("file")
                check(file.optBoolean("allowDownload", true)) {
                    file.optString("disallowDownloadMessage", "无法下载")
                }
                val url = URL(URL("https://$host/"), file.getString("downloadLink"))
                val conn = url.openConnection() as HttpURLConnection
                val start = tmp.length()
                val etag = app.get("etag-$key")
                val resume = start > 0 && etag.isNotEmpty()
                if (resume) {
                    conn.setRequestProperty("Range", "bytes=$start-")
                    conn.setRequestProperty("If-Range", etag)
                }
                conn.connectTimeout = 15000
                conn.readTimeout = 30000
                conn.setRequestProperty("Accept-Encoding", "identity")
                try {
                    val code = conn.responseCode
                    if (code == 416) {
                        tmp.delete()
                        error("续传失效，请重试")
                    }
                    check(code == 200 || code == 206) { "下载失败（HTTP $code）" }
                    val append = code == 206
                    if (append)
                        check(
                            resume &&
                                conn.getHeaderField("Content-Range")?.startsWith("bytes $start-") ==
                                    true
                        ) {
                            "续传响应不匹配"
                        }
                    val validator =
                        conn.getHeaderField("ETag")?.takeUnless { it.startsWith("W/") }
                            ?: conn.getHeaderField("Last-Modified").orEmpty()
                    val base = if (append) start else 0L
                    val len = conn.contentLengthLong
                    val total = if (len > 0) len + base else -1L
                    var bytes = base
                    val now = System.currentTimeMillis()
                    var last = now
                    conn.inputStream.use { input ->
                        java.io.FileOutputStream(tmp, append).use { output ->
                            app.put("etag-$key", validator)
                            val data = ByteArray(65536)
                            while (true) {
                                ensureActive()
                                val n = input.read(data)
                                if (n < 0) break
                                output.write(data, 0, n)
                                bytes += n
                                val time = System.currentTimeMillis()
                                if (time - last > 500) {
                                    last = time
                                    val progress =
                                        if (total > 0) "${bytes*100/total}%" else "${bytes/1024} KB"
                                    state(
                                        "下载中",
                                        "$progress · ${(bytes-base)*1000/(time-now)/1024} KB/s",
                                    )
                                }
                            }
                        }
                    }
                    check(total < 0 || bytes == total) { "下载中断" }
                } finally {
                    conn.disconnect()
                }
                ensureActive()
                val b = tmp.inputStream().use { app.library.ingest(it, "$title.$ext", ref) }
                val keep = job.getBoolean("keep")
                withContext(Dispatchers.Main) {
                    if (keep && app.books.none { it.id == b.id }) app.update(b)
                }
                val dest = app.get("dest")
                if (keep && dest.isNotBlank()) {
                    val folder = DocumentFile.fromTreeUri(app, Uri.parse(dest)) ?: error("请重新选择目录")
                    val uri =
                        folder
                            .createFile(
                                if (b.pdf) "application/pdf" else "application/epub+zip",
                                "${b.title.cleanName()}.$ext",
                            )
                            ?.uri ?: error("图书已入架，无法保存到指定目录")
                    val out = app.contentResolver.openOutputStream(uri) ?: error("无法写入目录")
                    out.use { app.file(b).inputStream().use { src -> src.copyTo(it) } }
                }
                tmp.delete()
                state("已完成")
                withContext(Dispatchers.Main) {
                    if (job.optBoolean("send")) app.submitBook(b, !keep)
                    else app.notice = "《$title》已加入书架"
                }
                Result.success()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state("失败", e.message ?: "下载失败")
                Result.failure()
            }
        }
}

@Composable
fun Downloads() {
    val app = Ctx.current
    var jobs by remember { mutableStateOf(app.downloadList()) }
    var dest by remember { mutableStateOf(app.get("dest")) }
    val pick =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                app.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
                dest = uri.toString()
                app.put("dest", dest)
            }
        }
    LaunchedEffect(Unit) {
        while (isActive) {
            jobs = app.downloadList()
            delay(700)
        }
    }
    Text("下载完成后自动加入本地书架，可另外保存到指定文件夹。", fontSize = 13.sp, color = Muted)
    Text(Uri.parse(dest).lastPathSegment ?: "仅保存在应用内")
    Row {
        TextButton({ pick.launch(null) }) { Text("选择目录") }
        if (dest.isNotEmpty())
            TextButton({
                dest = ""
                app.put("dest", "")
            }) {
                Text("恢复默认")
            }
    }
    if (jobs.isEmpty()) Text("暂无下载任务", color = Muted)
    for (job in jobs) {
        val status = job.getString("state")
        val key = job.getString("key")
        fun stop(cancel: Boolean) {
            app.storeJob(job.put("state", if (cancel) "已取消" else "暂停").put("detail", ""))
            WorkManager.getInstance(app).cancelUniqueWork(key)
            if (cancel) File(app.cacheDir, "$key.part").delete()
        }
        HorizontalDivider()
        Text(job.optString("title"))
        Text(status + "　" + job.optString("detail"), fontSize = 13.sp, color = Muted)
        Row {
            if (status == "下载中" || status == "排队中") TextButton({ stop(false) }) { Text("暂停") }
            if (status in listOf("暂停", "失败"))
                TextButton({ app.schedule(job) }) { Text(if (status == "失败") "重试" else "继续") }
            if (status !in listOf("已完成", "已取消")) TextButton({ stop(true) }) { Text("取消") }
        }
    }
}
