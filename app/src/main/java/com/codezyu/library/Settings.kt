package com.codezyu.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import java.util.Properties
import javax.mail.*
import javax.mail.internet.*
import kotlinx.coroutines.*
import org.json.*

@Composable
fun Field(name: String, value: String, hide: Boolean = false, change: (String) -> Unit) {
    OutlinedTextField(
        value,
        change,
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        label = { Text(name) },
        singleLine = true,
        visualTransformation =
            if (hide) PasswordVisualTransformation() else VisualTransformation.None,
    )
}

@Composable
fun Profile() {
    val app = Ctx.current
    val nav = Nav.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Heading("我的")
        val entries =
            listOf(
                Triple("账号与域名", Icons.Outlined.ManageAccounts, app.account()?.name ?: "未登录"),
                Triple("下载管理", Icons.Outlined.Download, "任务与目录"),
                Triple(
                    "Kindle 推送",
                    Icons.AutoMirrored.Outlined.SendToMobile,
                    app.get("to").ifBlank { "未设置" },
                ),
                Triple("AI 阅读助手", Icons.Outlined.AutoAwesome, "OpenCode Go"),
                Triple("阅读与外观", Icons.Outlined.TextFields, "启动页与阅读偏好"),
                Triple("应用更新", Icons.Outlined.SystemUpdate, "当前版本 v${BuildConfig.VERSION_NAME}"),
            )
        Column(
            Modifier.widthIn(max = 680.dp)
                .fillMaxWidth()
                .align(Alignment.CenterHorizontally)
                .padding(horizontal = 6.dp)
        ) {
            entries.forEachIndexed { index, (s, i, label) ->
                ListItem(
                    headlineContent = { Text(s, fontSize = 16.sp, fontWeight = FontWeight.Medium) },
                    supportingContent = {
                        Text(
                            label,
                            fontSize = 13.sp,
                            color = Muted,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    },
                    leadingContent = {
                        Box(
                            Modifier.size(39.dp)
                                .background(
                                    Buff,
                                    androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(i, null, tint = Ink, modifier = Modifier.size(21.dp))
                        }
                    },
                    trailingContent = {
                        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null)
                    },
                    modifier = Modifier.clickable { nav.preferences = s },
                    colors = ListItemDefaults.colors(containerColor = Paper),
                )
                if (index != entries.lastIndex)
                    HorizontalDivider(Modifier.padding(start = 71.dp, end = 15.dp))
            }
        }
    }
}

@Composable
fun SettingsPage(page: String) {
    val nav = Nav.current
    val app = Ctx.current
    BackHandler { nav.preferences = "" }
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Action(Icons.AutoMirrored.Outlined.ArrowBack, "返回") { nav.preferences = "" }
            Text(page, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        }
        HorizontalDivider()
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (page) {
                "账号与域名" -> Accounts()
                "AI 阅读助手" -> GoSettings()
                "Kindle 推送" -> MailSettings()
                "下载管理" -> Downloads()
                "应用更新" -> UpdatePage()
                else -> {
                    var home by remember { mutableIntStateOf(app.get("home", "1").toInt()) }
                    Text("启动时打开")
                    Choices(listOf("找书", "书架"), home) {
                        home = it
                        app.put("home", it.toString())
                    }
                    Text("阅读时点「Aa」可调整字体、行距与底色，设为本机默认或应用到同分类。固定版式沿用原书排版。", color = Muted)
                    Text("长按书架中的图书可批量分类。", color = Muted)
                }
            }
        }
    }
}

@Composable
fun Accounts() {
    val app = Ctx.current
    val scope = rememberCoroutineScope()
    var host by remember { mutableStateOf(app.host()) }
    var hosts by remember { mutableStateOf(app.hosts()) }
    var custom by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<String?>(null) }
    var all by remember { mutableStateOf(app.accounts()) }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var health by remember { mutableStateOf(mapOf<String, String>()) }
    fun select(h: String) {
        host = h
        app.put("host", h)
        message = ""
    }
    fun checkHosts(switch: Boolean) {
        scope.launch {
            checking = true
            health =
                hosts
                    .map { h ->
                        async(Dispatchers.IO) {
                            val start = System.currentTimeMillis()
                            h to
                                runCatching {
                                        eapi(h, "info/domains")
                                        "${System.currentTimeMillis()-start} ms"
                                    }
                                    .getOrDefault("不可用")
                        }
                    }
                    .awaitAll()
                    .toMap()
            if (switch)
                health
                    .filterValues { it.endsWith(" ms") }
                    .minByOrNull { it.value.substringBefore(" ").toLong() }
                    ?.let { select(it.key) }
            checking = false
        }
    }
    Text("当前域名　$host", fontWeight = FontWeight.SemiBold)
    Text("仅登录自己确认的站点。账号会话按域名保存，切换到新域名后需单独登录。", fontSize = 13.sp, color = Muted)
    hosts.forEach { h ->
        Row(
            Modifier.fillMaxWidth().clickable { select(h) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = h == host, onClick = { select(h) })
            Text(h, Modifier.weight(1f))
            Text(health[h].orEmpty(), fontSize = 12.sp, color = Muted)
            if (h !in defaultHosts)
                Action(Icons.Outlined.Edit, "编辑域名") {
                    editing = h
                    custom = h
                }
        }
    }
    Row {
        TextButton({ checkHosts(false) }, enabled = !checking) {
            Text(if (checking) "检测中…" else "检测可用性")
        }
        TextButton({ checkHosts(true) }, enabled = !checking) { Text("自动选择最快域名") }
    }
    Field("自定义域名", custom) { custom = it }
    if (custom.isNotBlank())
        TextButton({
            val h = custom.trim().removePrefix("https://").trimEnd('/').lowercase()
            if (Regex("[a-z0-9.-]+[.][a-z]+").matches(h)) {
                val old = hosts.filter { it !in defaultHosts && it != editing }
                hosts = (defaultHosts + old + h).distinct()
                app.put("domains", hosts.filter { it !in defaultHosts }.joinToString("\n"))
                select(h)
                custom = ""
                editing = null
            } else message = "请输入域名"
        }) {
            Text(if (editing == null) "保存并选择" else "更新并选择")
        }
    if (editing != null)
        TextButton({
            editing = null
            custom = ""
        }) {
            Text("取消编辑")
        }
    HorizontalDivider()
    all.forEach { a ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${a.name}\n${a.host}",
                Modifier.weight(1f).clickable {
                    all = listOf(a) + (all - a)
                    app.setAccounts(all)
                    select(a.host)
                },
                color = if (a == all.firstOrNull { it.host == host }) Accent else Ink,
            )
            TextButton({
                all = all - a
                app.setAccounts(all)
                message = ""
            }) {
                Text("退出")
            }
        }
    }
    all.firstOrNull { it.host == host }
        ?.let { account ->
            TextButton({
                scope.launch {
                    message =
                        runCatching {
                                val o =
                                    withContext(Dispatchers.IO) {
                                        eapi(host, "user/profile", account).getJSONObject("user")
                                    }
                                "今日已用 ${o.optInt("downloads_today",o.optInt("dailyDownloadsCount"))} / ${o.optInt("downloads_limit",o.optInt("dailyDownloadLimit"))}"
                            }
                            .getOrElse { it.message.orEmpty() }
                }
            }) {
                Text("查看今日额度")
            }
        }
    Text("添加账号", fontWeight = FontWeight.SemiBold)
    Field("邮箱", user) { user = it }
    Field("密码", pass, true) { pass = it }
    Text(message, color = Accent)
    Button(
        {
            val endpoint = host
            scope.launch {
                message = "正在登录…"
                runCatching {
                        val account =
                            withContext(Dispatchers.IO) { login(endpoint, user.trim(), pass) }
                        all = listOf(account) + all.filterNot { it.ref == account.ref }
                        app.setAccounts(all)
                        pass = ""
                        message = "已登录"
                    }
                    .onFailure { message = it.message ?: "登录失败" }
            }
        },
        enabled = user.isNotBlank() && pass.isNotEmpty(),
    ) {
        Text("登录 $host")
    }
}

@Composable
fun GoSettings() {
    val app = Ctx.current
    val scope = rememberCoroutineScope()
    var editingPrompts by remember { mutableStateOf(false) }
    if (editingPrompts) PromptEditor(PromptKind.SYSTEM) { editingPrompts = false }
    var token by remember { mutableStateOf(app.secret("go")) }
    var model by remember { mutableStateOf(app.get("model")) }
    var effort by remember { mutableStateOf(app.get("effort")) }
    var models by remember { mutableStateOf(emptyList<JSONObject>()) }
    var msg by remember { mutableStateOf("") }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("OpenCode Go", Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        TextButton(onClick = { editingPrompts = true }) {
            Icon(Icons.Outlined.Edit, null, Modifier.size(16.dp))
            Text(" 编辑提示词")
        }
    }
    Text("用于全书摘要和带出处的问答。云端请求会使用账号额度。Go 主要面向编程代理，请先确认订阅适用范围。", fontSize = 13.sp, color = Muted)
    Field("API Key", token, true) { token = it }
    Field("模型 ID", model) {
        model = it
        effort = ""
    }
    TextButton(
        {
            scope.launch {
                msg = "加载中…"
                runCatching {
                        models = withContext(Dispatchers.IO) { GoService(token.trim()).models() }
                        msg = "可选模型 ${models.size} 个"
                    }
                    .onFailure { msg = it.message ?: "加载失败" }
            }
        },
        enabled = token.isNotBlank(),
    ) {
        Text("获取可用模型")
    }
    val info = models.find { it.optString("id") == model }
    val reasoning = info?.optJSONObject("capabilities")?.optJSONObject("reasoning")
    val options = reasoning?.optJSONArray("effort")
    if (options != null) {
        val levels = listOf("") + (0 until options.length()).map { options.getString(it) }
        Choices(levels.map { it.ifEmpty { "默认" } }, levels.indexOf(effort)) { effort = levels[it] }
    }
    Button({
        app.saveSecret("go", token.trim())
        app.put("model", model.trim())
        app.put("effort", effort)
        val limit = info?.optJSONObject("limit")
        if (limit != null)
            app.put("inputLimit", limit.optInt("input", limit.optInt("context")).toString())
        else app.put("inputLimit", "")
        msg = "已保存"
    }) {
        Text("保存")
    }
    Text(msg, color = Accent)
    for (m in models) TextButton({
        model = m.optString("id")
        effort = ""
    }) {
        Text(m.optString("id"))
    }
}

data class Mail(
    val from: String,
    val to: String,
    val host: String,
    val port: String,
    val password: String,
)

fun LibraryApp.mail() =
    Mail(get("from"), get("to"), get("smtp"), get("port", "465"), secret("smtpPass"))

fun sendMail(settings: Mail, file: java.io.File?, filename: String) {
    val s = settings
    val props =
        Properties().apply {
            put("mail.smtp.auth", "true")
            put("mail.smtp.ssl.checkserveridentity", "true")
            put("mail.smtp.connectiontimeout", "15000")
            put("mail.smtp.timeout", "60000")
            if (s.port == "465") put("mail.smtp.ssl.enable", "true")
            else {
                put("mail.smtp.starttls.enable", "true")
                put("mail.smtp.starttls.required", "true")
            }
        }
    val session = Session.getInstance(props)
    val msg =
        MimeMessage(session).apply {
            setFrom(InternetAddress(s.from))
            setRecipient(Message.RecipientType.TO, InternetAddress(s.to))
            setSubject(filename, "UTF-8")
            if (file == null) setText("图书馆邮件配置测试", "UTF-8")
            else {
                val part = MimeBodyPart()
                part.attachFile(file)
                part.fileName = MimeUtility.encodeText(filename, "UTF-8", "B")
                setContent(MimeMultipart().apply { addBodyPart(part) })
            }
            saveChanges()
        }
    val transport = session.getTransport("smtp")
    try {
        transport.connect(s.host, s.port.toInt(), s.from, s.password)
        transport.sendMessage(msg, msg.allRecipients)
    } finally {
        runCatching { transport.close() }
    }
}

@Composable
fun MailSettings() {
    val app = Ctx.current
    val scope = rememberCoroutineScope()
    var mail by remember { mutableStateOf(app.mail()) }
    var msg by remember { mutableStateOf("") }
    var keep by remember { mutableStateOf(app.get("keep", "1") == "1") }
    Text("将发件邮箱加入亚马逊认可的个人文档邮箱列表。465 使用 SSL，其他端口使用 STARTTLS。", color = Muted, fontSize = 13.sp)
    Field("Kindle 接收邮箱", mail.to) { mail = mail.copy(to = it.trim()) }
    Field("发件邮箱", mail.from) { mail = mail.copy(from = it.trim()) }
    Field("SMTP 服务器", mail.host) { mail = mail.copy(host = it.trim()) }
    Row {
        listOf("QQ" to "smtp.qq.com", "163" to "smtp.163.com", "Gmail" to "smtp.gmail.com")
            .forEach { (name, h) ->
                TextButton({ mail = mail.copy(host = h, port = "465") }) { Text(name) }
            }
    }
    Field("端口", mail.port) { mail = mail.copy(port = it.trim()) }
    Field("应用密码或授权码", mail.password, true) { mail = mail.copy(password = it) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(keep, { keep = it })
        Text("保留推送时下载的图书")
    }
    Row {
        Button({
            app.put("from", mail.from)
            app.put("to", mail.to)
            app.put("smtp", mail.host)
            app.put("port", mail.port)
            app.saveSecret("smtpPass", mail.password)
            app.put("keep", if (keep) "1" else "0")
            msg = "已保存"
        }) {
            Text("保存")
        }
        TextButton(
            {
                scope.launch {
                    msg = "正在测试…"
                    msg =
                        runCatching {
                                withContext(Dispatchers.IO) { sendMail(mail, null, "图书馆 · 测试邮件") }
                                "邮件已提交，测试邮件不含附件"
                            }
                            .getOrElse { it.message ?: "发送失败" }
                }
            },
            enabled = mail.password.isNotBlank(),
        ) {
            Text("发送测试邮件")
        }
    }
    if (msg.isNotBlank()) Text(msg, color = Accent)
    HorizontalDivider()
    Text("推送记录", fontWeight = FontWeight.SemiBold)
    Text(app.get("sent", "暂无记录"), fontSize = 13.sp)
}

@Composable
fun MailDialog(book: Book) {
    val app = Ctx.current
    val nav = Nav.current
    val settings = remember { app.mail() }
    val ready = settings.to.isNotBlank() && settings.password.isNotBlank()
    AlertDialog(
        onDismissRequest = { nav.send = null },
        title = { Text("发送到 Kindle") },
        text = {
            Text(
                if (ready) "${book.title}（${book.ext.uppercase()}）\n${settings.to}"
                else "请先在「我的 → Kindle 推送」配置邮箱。"
            )
        },
        confirmButton = {
            TextButton({
                nav.send = null
                if (ready) app.submitBook(book)
                else {
                    nav.current = null
                    nav.preferences = "Kindle 推送"
                }
            }) {
                Text(if (ready) "确认发送" else "去设置")
            }
        },
        dismissButton = { TextButton({ nav.send = null }) { Text("取消") } },
    )
}

fun LibraryApp.submitBook(book: Book, temporary: Boolean = false) {
    notice = "正在发送《${book.title}》…"
    scope.launch {
        val result =
            runCatching {
                    withContext(Dispatchers.IO) {
                        sendMail(mail(), file(book), "${book.title.cleanName()}.${book.ext}")
                    }
                    if (temporary && books.none { it.id == book.id }) file(book).delete()
                    "邮件已提交，请在 Kindle 查收"
                }
                .getOrElse { "提交失败：${it.message}" }
        val stamp =
            java.text
                .SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA)
                .format(java.util.Date())
        put("sent", "$stamp　${book.title}\n$result\n" + get("sent"))
        notice = result
    }
}
