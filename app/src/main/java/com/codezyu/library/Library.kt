package com.codezyu.library

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Size
import androidx.compose.runtime.*
import androidx.core.content.FileProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.File
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.coverFitting
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser

data class Book(
    val id: String,
    val title: String,
    val author: String,
    val ext: String,
    val opened: Long = 0,
    val progress: Int = 0,
    val category: String = "",
    val source: String = "",
    val imported: Long = System.currentTimeMillis(),
) {
    val pdf
        get() = ext == "pdf"

    val status
        get() =
            when {
                progress >= 100 -> "已读"
                opened > 0 -> "在读"
                else -> "未读"
            }

    fun json() =
        JSONObject()
            .put("id", id)
            .put("title", title)
            .put("author", author)
            .put("ext", ext)
            .put("opened", opened)
            .put("progress", progress)
            .put("category", category)
            .put("source", source)
            .put("imported", imported)

    companion object {
        fun read(o: JSONObject) =
            Book(
                o.getString("id"),
                o.getString("title"),
                o.optString("author"),
                o.getString("ext"),
                o.optLong("opened"),
                o.optInt("progress"),
                o.optString("category"),
                o.optString("source"),
                o.optLong("imported"),
            )
    }
}

fun JSONArray.objects() = (0 until length()).mapNotNull { optJSONObject(it) }

fun String.cleanName() = replace(Regex("""[/\\:*?"<>|]"""), "_").take(90).trim().ifBlank { "图书" }

class LibraryApp : Application() {
    val prefs by lazy { getSharedPreferences("library", MODE_PRIVATE) }
    val files by lazy { File(filesDir, "books").apply { mkdirs() } }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val books = mutableStateListOf<Book>()
    // Only running summaries are retained when the reader is closed.
    internal val summaries = mutableMapOf<String, ReadingAI>()
    val prompts by lazy { PromptStore(this) }
    val library by lazy { LibraryEngine(this) }
    val updates by lazy { AppUpdates(this) }
    var notice by mutableStateOf("")
    var busy by mutableIntStateOf(0)

    override fun onCreate() {
        super.onCreate()
        PDFBoxResourceLoader.init(this)
        books.addAll(JSONArray(get("books", "[]")).objects().map(Book::read))
    }

    fun get(key: String, fallback: String = "") = prefs.getString(key, fallback) ?: fallback

    fun put(key: String, value: String) = prefs.edit().putString(key, value).apply()

    fun file(b: Book) = File(files, "${b.id}.${b.ext}")

    fun cover(id: String) = File(files, "$id.jpg")

    fun update(b: Book) {
        val index = books.indexOfFirst { it.id == b.id }
        if (index < 0) books.add(b) else books[index] = b
        put("books", JSONArray(books.map(Book::json)).toString())
    }

    fun share(b: Book, external: Boolean = false) {
        val uri = FileProvider.getUriForFile(this, "$packageName.files", file(b))
        val mime =
            when (b.ext) {
                "pdf" -> "application/pdf"
                "epub" -> "application/epub+zip"
                else -> "application/octet-stream"
            }
        val intent =
            if (external) Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
            else Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(intent, b.title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun import(uris: List<Uri>) =
        scope.launch {
            var count = 0
            val errors = mutableListOf<String>()
            busy++
            try {
                for (uri in uris) {
                    try {
                        val book =
                            withContext(Dispatchers.IO) {
                                val name =
                                    contentResolver
                                        .query(
                                            uri,
                                            arrayOf(OpenableColumns.DISPLAY_NAME),
                                            null,
                                            null,
                                            null,
                                        )
                                        ?.use { if (it.moveToFirst()) it.getString(0) else null }
                                        ?: "图书"
                                contentResolver.openInputStream(uri)!!.use {
                                    library.ingest(it, name)
                                }
                            }
                        if (books.none { it.id == book.id }) {
                            update(book)
                            count++
                        }
                    } catch (e: Exception) {
                        errors += e.message ?: "无法打开文件"
                    }
                }
                notice =
                    if (errors.isNotEmpty()) "已导入 $count 本 · ${errors.first()}"
                    else if (count == 0) "所选图书已在书架" else "已导入 $count 本图书"
            } finally {
                busy--
            }
        }
}

class LibraryEngine(private val app: LibraryApp) {
    private val http = DefaultHttpClient()
    private val assets = AssetRetriever(app.contentResolver, http)
    private val opener =
        PublicationOpener(DefaultPublicationParser(app, http, assets, pdfFactory = null))

    suspend fun open(file: File): Publication {
        val asset = assets.retrieve(file).getOrNull() ?: error("无法识别 EPUB 文件")
        return opener.open(asset, allowUserInteraction = false).getOrNull() ?: error("打开 EPUB 失败")
    }

    suspend fun ingest(stream: InputStream, name: String, source: String = ""): Book {
        val digest = MessageDigest.getInstance("SHA-256")
        val tmp = File.createTempFile("import", ".tmp", app.cacheDir)
        try {
            DigestInputStream(stream, digest).use { input ->
                tmp.outputStream().use { input.copyTo(it) }
            }
            val id = digest.digest().joinToString("") { "%02x".format(it) }
            val head = tmp.inputStream().use { String(it.readNBytesCompat(5)) }
            val ext =
                when {
                    head.startsWith("%PDF") -> "pdf"
                    head.startsWith("PK") -> "epub"
                    else -> error("目前支持 EPUB 和 PDF")
                }
            val title = name.substringBeforeLast('.').ifBlank { "未命名图书" }
            val entry = Book(id, title, "", ext, source = source)
            val file = app.file(entry)
            val existed = file.exists()
            if (!existed) check(tmp.renameTo(file)) { "保存文件失败" }
            try {
                return if (ext == "epub") {
                    val pub = open(file)
                    try {
                        runCatching { pub.coverFitting(Size(360, 540))?.let { saveCover(id, it) } }
                        entry.copy(
                            title = pub.metadata.title?.takeIf(String::isNotBlank) ?: title,
                            author = pub.metadata.authors.joinToString("、") { it.name },
                        )
                    } finally {
                        pub.close()
                    }
                } else {
                    PdfRenderer(
                            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                        )
                        .use { renderer ->
                            renderer.openPage(0).use { page ->
                                saveCover(id, page.renderBitmap(340))
                            }
                        }
                    runCatching {
                            PDDocument.load(file).use { doc ->
                                val meta = doc.documentInformation
                                entry.copy(
                                    title = meta.title?.takeIf(String::isNotBlank) ?: title,
                                    author = meta.author.orEmpty(),
                                )
                            }
                        }
                        .getOrDefault(entry)
                }
            } catch (t: Throwable) {
                if (!existed) file.delete()
                throw t
            }
        } finally {
            tmp.delete()
        }
    }

    private fun saveCover(id: String, bmp: Bitmap) {
        app.cover(id).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 87, it) }
    }
}

private fun InputStream.readNBytesCompat(n: Int) = ByteArray(n).also { read(it) }

fun PdfRenderer.Page.renderBitmap(w: Int): Bitmap {
    val bitmap =
        Bitmap.createBitmap(
            w,
            (w.toFloat() * height / width).toInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
    bitmap.eraseColor(android.graphics.Color.WHITE)
    render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
    return bitmap
}
