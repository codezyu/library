package com.codezyu.library

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.*
import org.json.*

private val key by lazy {
    val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    ks.getKey("library", null) as? SecretKey
        ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(
                        "library",
                        KeyProperties.PURPOSE_DECRYPT or KeyProperties.PURPOSE_ENCRYPT,
                    )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
            generateKey()
        }
}

fun LibraryApp.saveSecret(id: String, value: String) {
    if (value.isBlank()) {
        put(id, "")
        return
    }
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, key)
    put(id, Base64.encodeToString(cipher.iv + cipher.doFinal(value.toByteArray()), Base64.NO_WRAP))
}

fun LibraryApp.secret(id: String): String =
    runCatching {
            if (get(id).isBlank()) return ""
            val raw = Base64.decode(get(id), Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, raw, 0, 12))
            String(cipher.doFinal(raw, 12, raw.size - 12))
        }
        .getOrDefault("")

fun jsonRequest(
    endpoint: String,
    body: String? = null,
    json: Boolean = false,
    setup: HttpURLConnection.() -> Unit = {},
): JSONObject {
    val conn = URL(endpoint).openConnection() as HttpURLConnection
    try {
        conn.connectTimeout = 10000
        conn.readTimeout = if (json) 120000 else 30000
        conn.instanceFollowRedirects = false
        conn.setRequestProperty("Accept", "application/json")
        conn.setRequestProperty("User-Agent", "LibraryAndroid/0.1")
        conn.setup()
        if (body != null) {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty(
                "Content-Type",
                if (json) "application/json" else "application/x-www-form-urlencoded",
            )
            conn.outputStream.use { it.write(body.toByteArray()) }
        }
        val status = conn.responseCode
        val content =
            (if (status in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()
                ?.use { it.readText() }
                .orEmpty()
        val obj = runCatching { JSONObject(content) }.getOrNull()
        if (status !in 200..299 || obj == null)
            error(
                obj?.optJSONObject("error")?.optString("message")
                    ?: obj?.optString("error")?.takeIf { it.isNotBlank() }
                    ?: "请求未成功（HTTP $status）"
            )
        return obj
    } finally {
        conn.disconnect()
    }
}

data class Account(val host: String, val name: String, val id: String, val token: String) {
    fun json() = JSONObject().put("host", host).put("name", name).put("id", id).put("token", token)

    val ref
        get() = "$host/$id"
}

fun LibraryApp.accounts() =
    JSONArray(secret("accounts").ifBlank { "[]" }).objects().map {
        Account(
            it.getString("host"),
            it.getString("name"),
            it.getString("id"),
            it.getString("token"),
        )
    }

fun LibraryApp.setAccounts(all: List<Account>) {
    saveSecret("accounts", JSONArray(all.map { it.json() }).toString())
}

val defaultHosts = listOf("zlib.bz", "z-lib.by", "z-library.ec", "z-lib.gd")

fun LibraryApp.hosts() =
    (defaultHosts + get("domains").lines()).filter(String::isNotBlank).distinct()

fun LibraryApp.host() = get("host", defaultHosts.first())

fun LibraryApp.account(host: String = host()) = accounts().firstOrNull { it.host == host }

fun form(data: Map<String, String>) =
    data.entries.joinToString("&") {
        URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8")
    }

fun eapi(
    host: String,
    path: String,
    account: Account? = null,
    fields: Map<String, String>? = null,
): JSONObject {
    val obj =
        jsonRequest("https://$host/eapi/$path", fields?.let(::form)) {
            setRequestProperty("source", "android")
            if (account != null && host == account.host) {
                setRequestProperty(
                    "Cookie",
                    "remix_userid=${account.id}; remix_userkey=${account.token}",
                )
                setRequestProperty("remix-userid", account.id)
                setRequestProperty("remix-userkey", account.token)
            }
        }
    check(obj.optInt("success") == 1) { obj.optString("error").ifBlank { "请求未成功，请检查账号与域名" } }
    return obj
}

fun login(host: String, user: String, password: String): Account {
    val result =
        eapi(host, "user/login", fields = mapOf("email" to user, "password" to password))
            .getJSONObject("user")
    val token = result.optString("remix_userkey").ifBlank { result.optString("remix_user_key") }
    check(token.isNotBlank()) { "登录未返回有效会话" }
    return Account(host, user, result.getString("id"), token)
}

data class RemoteBook(val raw: JSONObject) {
    fun field(k: String) = if (raw.isNull(k)) "" else raw.optString(k)

    val title = field("title")
    val author = field("author")
    val id = field("id")
    val hash = field("hash")
    val ref = "$id/$hash"
    val ext = field("extension").lowercase()
    val label =
        listOf(
                ext.uppercase(),
                field("filesizeString").ifBlank {
                    raw.optLong("filesize")
                        .takeIf { it > 0 }
                        ?.let { "%.1f MB".format(it / 1048576.0) } ?: ""
                },
            )
            .filter(String::isNotBlank)
            .joinToString("  ")
    val version =
        listOf(field("translator"), field("publisher"), field("year"), field("edition"))
            .filter(String::isNotBlank)
            .joinToString(" · ")
    val group =
        if (author.isBlank() || title.isBlank()) ref
        else title.trim().lowercase() + "\n" + author.trim().lowercase()
}

fun JSONObject.remoteList(): List<RemoteBook> =
    optJSONArray("books")?.objects()?.map { RemoteBook(it.optJSONObject("book") ?: it) }.orEmpty()

const val GO = "https://opencode.ai/inference/go"

class GoService(val token: String, val model: String = "", val session: String = "") {
    fun models() =
        jsonRequest("$GO/v1/models") { setRequestProperty("Authorization", "Bearer $token") }
            .getJSONArray("data")
            .objects()
            .filter { it.optString("type", "chat") == "chat" }

    fun complete(prompt: String, effort: String): String {
        val msgs =
            JSONArray()
                .put(
                    JSONObject()
                        .put("role", "system")
                        .put("content", "你是中文阅读助手。只依据提供的书中资料作答，清晰区分书中事实与归纳。资料不足时明确说明。")
                )
                .put(JSONObject().put("role", "user").put("content", prompt))
        val body = JSONObject().put("model", model).put("messages", msgs)
        if (effort.isNotBlank()) body.put("reasoning_effort", effort)
        val result =
            jsonRequest("$GO/openai/v1/chat/completions", body.toString(), true) {
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("x-opencode-session", session)
            }
        val choice = result.getJSONArray("choices").getJSONObject(0)
        check(choice.optString("finish_reason") != "length") { "回答超过模型长度限制" }
        val message = choice.getJSONObject("message")
        return message.optString("content").takeIf { !message.isNull("content") && it.isNotBlank() }
            ?: error("未返回文本")
    }
}
