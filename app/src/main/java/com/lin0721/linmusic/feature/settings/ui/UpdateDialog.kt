package com.lin0721.linmusic.feature.settings.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.lin0721.linmusic.core.i18n.S
import com.lin0721.linmusic.core.log.AppLogger
import com.lin0721.linmusic.core.ui.components.MelodiaTextButton
import com.lin0721.linmusic.core.ui.components.ToastManager
import com.lin0721.linmusic.core.ui.theme.MelodiaColors
import com.lin0721.linmusic.core.update.domain.UpdateInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

private const val TAG = "UpdateDialog"
private const val CHECKSUM_ERROR = "checksum mismatch"

// 全局更新弹窗：自建更新源支持应用内下载 + sha256 校验 + 安装；GitHub 回退链路仍跳发布页
@Composable
fun UpdateDialog(
    info: UpdateInfo,
    onDismiss: () -> Unit,
    onHide: () -> Unit,
    onIgnore: () -> Unit
) {
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val aa = S.settingsDetail.accountAbout
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }

    val openInBrowser: () -> Unit = {
        val url = info.downloadUrl ?: info.releasePageUrl
        runCatching { uriHandler.openUri(url) }
            .onSuccess { onHide() }
            .onFailure { e ->
                AppLogger.e(TAG, "打开发布页失败", e)
                ToastManager.showToast(aa.updateManualGithubToast)
            }
    }

    val downloadAndInstall: () -> Unit = {
        val url = info.downloadUrl
        if (url.isNullOrBlank()) {
            openInBrowser()
        } else {
            downloading = true
            progress = 0
            scope.launch {
                try {
                    val file = downloadAndVerify(context, info) { progress = it }
                    installApk(context, file)
                    onHide()
                } catch (e: Exception) {
                    AppLogger.e(TAG, "下载更新失败", e)
                    ToastManager.showToast(
                        if (e.message == CHECKSUM_ERROR) aa.updateChecksumFailed else aa.updateDownloadFailed
                    )
                } finally {
                    downloading = false
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = onHide,
        title = {
            val channelSuffix = if (info.isPrerelease) aa.betaSuffix else ""
            Text(aa.updateFoundTitle(info.versionName, channelSuffix), color = MelodiaColors.TextPrimary, fontWeight = FontWeight.Bold)
        },
        text = {
            Text(
                text = info.changelog.ifBlank { aa.updateEmptyNotes },
                color = MelodiaColors.TextSecondary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                modifier = Modifier
                    .heightIn(max = 240.dp)
                    .verticalScroll(rememberScrollState())
            )
        },
        confirmButton = {
            MelodiaTextButton(
                onClick = downloadAndInstall,
                enabled = !downloading
            ) {
                Text(
                    text = when {
                        downloading -> aa.updateDownloading.format(progress)
                        info.downloadUrl != null -> aa.updateInstallDirectly
                        else -> aa.updateGoDownload
                    },
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            Row {
                MelodiaTextButton(onClick = onIgnore) {
                    Text(aa.updateIgnoreVersion, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                }
                Spacer(modifier = Modifier.width(2.dp))
                MelodiaTextButton(onClick = onDismiss) {
                    Text(aa.updateLater, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                }
                if (info.downloadUrl != null) {
                    Spacer(modifier = Modifier.width(2.dp))
                    MelodiaTextButton(onClick = openInBrowser) {
                        Text(aa.updateOpenBrowser, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                    }
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium
    )
}

private suspend fun downloadAndVerify(
    context: Context,
    info: UpdateInfo,
    onProgress: (Int) -> Unit
): File = withContext(Dispatchers.IO) {
    val url = info.downloadUrl ?: throw IllegalStateException("missing downloadUrl")
    val dir = File(context.filesDir, "update").apply { if (!exists()) mkdirs() }
    val baseName = (info.sha256?.take(12) ?: info.versionName.filter { it.isLetterOrDigit() || it == '.' }) + ".apk"
    val file = File(dir, baseName)
    val tmp = File(dir, "$baseName.part")
    runCatching {
        val client = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
            val body = response.body ?: throw IllegalStateException("empty body")
            val total = body.contentLength()
            FileOutputStream(tmp).use { out ->
                body.byteStream().use { input ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val read = input.read(buf)
                        if (read == -1) break
                        out.write(buf, 0, read)
                        done += read
                        if (total > 0L) onProgress(((done * 100) / total).toInt().coerceIn(0, 100))
                    }
                    out.flush()
                }
            }
        }
        val expected = info.sha256
        if (!expected.isNullOrBlank() && !sha256File(tmp).equals(expected, ignoreCase = true)) {
            throw IllegalStateException(CHECKSUM_ERROR)
        }
        if (file.exists()) file.delete()
        if (!tmp.renameTo(file)) throw IllegalStateException("rename failed")
        file
    }.onFailure {
        tmp.delete()
    }.getOrThrow()
}

private fun sha256File(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    FileInputStream(file).use { input ->
        val buf = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buf)
            if (read == -1) break
            digest.update(buf, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

private fun installApk(context: Context, file: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
        setDataAndType(uri, "application/vnd.android.package-archive")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    if (intent.resolveActivity(context.packageManager) == null) {
        intent.action = Intent.ACTION_VIEW
    }
    context.startActivity(intent)
}
