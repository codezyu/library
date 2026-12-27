package com.codezyu.library

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.core.content.FileProvider
import androidx.core.graphics.drawable.toBitmap
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal data class UpdateStatus(
    val release: ReleaseInfo? = null,
    val task: String = "",
    val route: Route? = null,
    val progress: Int? = null,
    val ready: Boolean = false,
    val error: String = "",
) {
    val busy
        get() = task.isNotEmpty() || progress != null

    val newer
        get() =
            release != null &&
                release.version > checkNotNull(Version.parse(BuildConfig.VERSION_NAME))
}

@Suppress("DEPRECATION")
internal fun verifyPackage(context: Context, apk: File, release: ReleaseInfo) {
    val pm = context.packageManager
    val flags =
        if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
        else PackageManager.GET_SIGNATURES
    val archive =
        pm.getPackageArchiveInfo(apk.absolutePath, flags) ?: throw IOException("无法解析安装包，请重新下载")
    val installed = pm.getPackageInfo(context.packageName, flags)
    fun PackageInfo.signers() =
        if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners?.toSet()
        else signatures?.toSet()
    fun PackageInfo.code() =
        if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()
    if (
        archive.packageName != context.packageName ||
            archive.versionName != release.version.toString() ||
            archive.code() <= installed.code()
    )
        throw IOException("安装包与目标版本不符")
    val current = installed.signers()
    if (current.isNullOrEmpty() || current != archive.signers())
        throw IOException("安装包签名与当前应用不一致，无法覆盖安装")
}

class AppUpdates(private val app: LibraryApp) {
    internal val status = MutableStateFlow(UpdateStatus())
    private val dir = File(app.cacheDir, "updates")

    private fun runTask(initial: UpdateStatus, action: () -> UpdateStatus) {
        if (status.value.busy) return
        status.value = initial
        app.scope.launch(Dispatchers.IO) {
            status.value =
                try {
                    action()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    UpdateStatus(
                        initial.release,
                        error =
                            when (e) {
                                is java.net.UnknownHostException -> "无法连接更新服务，请检查网络"
                                is java.net.SocketTimeoutException -> "连接超时，请稍后重试"
                                is IOException -> e.message ?: "安装包下载失败"
                                else -> "无法读取更新信息，请稍后重试"
                            },
                    )
                }
        }
    }

    internal fun check() =
        runTask(UpdateStatus(task = "正在检查 GitHub 版本…")) {
            val release = Releases.check()
            val result = UpdateStatus(release)
            val apk = File(dir, release.name)
            if (result.newer && Releases.matches(apk, release)) {
                verifyPackage(app, apk, release)
                result.copy(ready = true)
            } else result
        }

    internal fun download(accelerated: Boolean) {
        val release = status.value.release ?: return
        if (!status.value.newer) return
        runTask(UpdateStatus(release, task = "正在连接…")) {
            val apk =
                Releases.download(release, dir, accelerated) { route, percent ->
                    status.value = UpdateStatus(release, route = route, progress = percent)
                }
            status.value = UpdateStatus(release, task = "正在核对应用版本和签名…")
            verifyPackage(app, apk, release)
            UpdateStatus(release, ready = true)
        }
    }

    internal suspend fun installer(): Intent? {
        val previous = status.value
        val release = previous.release ?: return null
        if (!previous.ready || previous.busy) return null
        status.value = previous.copy(task = "正在核对安装包…", error = "")
        return try {
            val intent =
                withContext(Dispatchers.IO) {
                    val apk = File(dir, release.name)
                    if (!Releases.matches(apk, release)) throw IOException("文件已失效")
                    verifyPackage(app, apk, release)
                    val uri = FileProvider.getUriForFile(app, app.packageName + ".files", apk)
                    Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            status.value = previous.copy(error = "")
            intent
        } catch (e: CancellationException) {
            status.value = previous
            throw e
        } catch (e: Exception) {
            status.value = UpdateStatus(release, error = "安装包已失效或签名不符，请重新下载")
            null
        }
    }

    internal fun showError(message: String) {
        status.update { it.copy(error = message) }
    }
}

@Composable
internal fun UpdatePage() {
    val app = Ctx.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val updater = app.updates
    val state by updater.status.collectAsState()
    val scope = rememberCoroutineScope()
    fun install() {
        scope.launch {
            val intent = updater.installer() ?: return@launch
            try {
                context.startActivity(intent)
            } catch (_: Exception) {
                updater.showError("无法打开系统安装程序，请从发布页下载安装")
            }
        }
    }
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (context.packageManager.canRequestPackageInstalls()) install()
            else updater.showError("安装需要授权。可点「安装更新」重新打开设置。")
        }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val icon = remember(app) {
                app.packageManager.getApplicationIcon(app.packageName).toBitmap(144, 144).asImageBitmap()
            }
            Image(icon, contentDescription = null, modifier = Modifier.size(44.dp))
            Column(Modifier.padding(start = 14.dp)) {
                Text("图书馆", fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                Text("当前版本 v${BuildConfig.VERSION_NAME}", color = Muted, fontSize = 14.sp)
            }
        }
        val release = state.release
        if (state.task.isNotEmpty()) {
            Text(state.task)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else if (release != null) {
            HorizontalDivider()
            if (state.newer) {
                Text(
                    "发现新版本 v${release.version}",
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                val kind = if (release.preview) "预发布版" else "正式版"
                Text(
                    "$kind · " + String.format(Locale.ROOT, "%.1f MB", release.size / 1048576.0),
                    color = Muted,
                )
                if (release.notes.isNotBlank())
                    Text(release.notes, lineHeight = 23.sp, fontSize = 14.sp)
                val progress = state.progress
                when {
                    progress != null -> {
                        Text("${state.route?.label}　$progress%")
                        LinearProgressIndicator(
                            progress = { progress / 100f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    state.ready -> {
                        Text("安装包和签名已核对", color = Muted)
                        Button(
                            {
                                if (context.packageManager.canRequestPackageInstalls()) install()
                                else
                                    try {
                                        permission.launch(
                                            Intent(
                                                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                                Uri.parse("package:${context.packageName}"),
                                            )
                                        )
                                    } catch (_: Exception) {
                                        updater.showError("请在系统设置中允许图书馆安装应用")
                                    }
                            },
                            Modifier.fillMaxWidth(),
                        ) {
                            Text("安装更新")
                        }
                    }
                    else -> {
                        Button({ updater.download(true) }, Modifier.fillMaxWidth()) { Text("加速下载") }
                        OutlinedButton({ updater.download(false) }, Modifier.fillMaxWidth()) {
                            Text("GitHub 直连下载")
                        }
                    }
                }
            } else Text("已是最新版本", color = Red, fontWeight = FontWeight.Medium)
        }
        if (state.error.isNotEmpty()) Text(state.error, color = MaterialTheme.colorScheme.error)
        if (!state.busy) {
            if (release == null || !state.newer)
                Button(updater::check, Modifier.fillMaxWidth()) {
                    Text(if (release == null) "检查更新" else "重新检查")
                }
            else TextButton(updater::check) { Text("重新检查") }
        }
        Text(
            "手动检查 GitHub 上的正式版和预发布版。加速下载依次尝试 gh-proxy.com、gh-proxy.org 和 GitHub 直连。选择直连时不经过镜像。",
            fontSize = 13.sp,
            color = Muted,
            lineHeight = 21.sp,
        )
        TextButton({
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES_PAGE)))
            } catch (_: Exception) {
                updater.showError("无法打开浏览器")
            }
        }) {
            Text("查看 GitHub 发布页")
        }
    }
}
