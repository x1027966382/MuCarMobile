package com.mucar.player.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.material3.LinearProgressIndicator
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 设置 · 关于：版本当前值、检查 GitHub Release 更新、软件介绍与项目地址。
 * 检查更新仅在用户点击时联网（GitHub releases/latest），不自动请求；
 * 版本比较/解析纯逻辑见 SettingsPolish（VersionCompare / GithubReleaseParser）。
 */
@Composable
internal fun SettingsAboutSection() {
    val ctx = LocalContext.current
    val card = MaterialTheme.colorScheme.surface
    val scope = rememberCoroutineScope()
    val versionName = remember(ctx) {
        runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
        }.getOrNull() ?: "未知版本"
    }
    val versionCode = remember(ctx) {
        runCatching {
            val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
        }.getOrNull() ?: 0L
    }

    var checking by remember { mutableStateOf(false) }
    var checkResult by remember { mutableStateOf<UpdateCheckResult?>(null) }
    var downloadJob by remember { mutableStateOf<Job?>(null) }
    var downloadProgress by remember { mutableStateOf<Float?>(null) }
    var downloadError by remember { mutableStateOf<String?>(null) }

    SectionHeader("关于")
    SettingsCard(cardColor = card) {
        Column(
            modifier = Modifier.fillMaxWidth().settingsAnchor("about.version")
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "MuMusic", style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        "安卓手机本地音乐播放器",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                SettingsValueText(
                    if (versionCode > 0) "v$versionName ($versionCode)" else "v$versionName",
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "以本地曲库为主，联网可选补全歌词/封面/详情，不联网也能完整播放。" +
                    "启用在线补全时并发访问 QQ音乐 / 网易云 / 酷狗音乐 / 酷我音乐四平台匹配。\n" +
                    "歌词优先级：文件内嵌歌词（ID3 USLT/SYLT、FLAC/Vorbis LYRICS 等）" +
                    "> 同名 .lrc > 在线搜索补全。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                "通知栏 / 锁屏不显示播放条时：请确认已允许通知，并且打开一次播放页让媒体会话激活。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    SectionHeader("软件更新")
    SettingsCard(cardColor = card) {
        ActionRow(
            icon = Icons.Rounded.Refresh,
            title = if (checking) "正在检查更新…" else "检查更新",
            subtitle = "向 GitHub 查询最新正式版（仅点击时联网）",
            value = "v$versionName",
            anchor = "about.update",
        ) {
            if (!checking) {
                checking = true
                checkResult = null
                scope.launch {
                    checkResult = fetchLatestRelease(versionName)
                    checking = false
                }
            }
        }
        checkResult?.let { result ->
            Divider()
            Column(
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            ) {
                Text(
                    result.headline,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                if (result.detail.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        result.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (result.release != null) {
                    Spacer(Modifier.height(10.dp))
                    val release = result.release
                    if (downloadProgress != null) {
                        LinearProgressIndicator(
                            progress = { downloadProgress ?: 0f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "正在下载 ${((downloadProgress ?: 0f) * 100).toInt()}%",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "取消",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.clickable { downloadJob?.cancel() }
                                    .padding(6.dp),
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .clickable {
                                    downloadError = null
                                    downloadProgress = 0f
                                    downloadJob = scope.launch {
                                        try {
                                            val apk = downloadUpdateApk(ctx, release) { f ->
                                                downloadProgress = f
                                            }
                                            downloadProgress = null
                                            installApk(ctx, apk)
                                        } catch (e: CancellationException) {
                                            downloadProgress = null
                                        } catch (e: Exception) {
                                            downloadProgress = null
                                            downloadError =
                                                "APP 内下载失败（${e.message ?: e.javaClass.simpleName}），" +
                                                    "可用下方浏览器下载。"
                                        }
                                    }
                                }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "APP 内下载并安装",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(4.dp))
                            androidx.compose.material3.Icon(
                                Icons.Rounded.ChevronRight, contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    downloadError?.let { err ->
                        Text(
                            err,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Spacer(Modifier.height(4.dp))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clickable {
                                runCatching {
                                    ctx.startActivity(
                                        Intent(
                                            Intent.ACTION_VIEW,
                                            Uri.parse(result.release.htmlUrl),
                                        ),
                                    )
                                }.onFailure {
                                    Toast.makeText(
                                        ctx, "没有可打开链接的应用", Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "打开 GitHub 下载页",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(4.dp))
                        androidx.compose.material3.Icon(
                            Icons.Rounded.ChevronRight, contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        "下载 APK 后直接安装即可覆盖升级，数据不会丢。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    SectionHeader("软件介绍")
    SettingsCard(cardColor = card) {
        Column(
            modifier = Modifier.fillMaxWidth().settingsAnchor("about.project")
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Text(
                "MuMusic",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(5.dp))
            Text(
                "安卓手机本地音乐播放器：本地曲库、在线搜索播放（MusicFree 插件）、" +
                    "Navidrome/Subsonic、歌词封面补全（四源 + 自建 LrcAPI）、" +
                    "智能混音与音效。数据保存在本机，联网功能均可关闭。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
                    .clickable {
                        runCatching {
                            ctx.startActivity(
                                Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse("https://github.com/x1027966382/MuMusic"),
                                ),
                            )
                        }.onFailure {
                            Toast.makeText(
                                ctx, "没有可打开链接的应用", Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                    .padding(vertical = 6.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "项目地址",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        "github.com/x1027966382/MuMusic",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(4.dp))
                androidx.compose.material3.Icon(
                    Icons.Rounded.ChevronRight, contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private data class UpdateCheckResult(
    val headline: String,
    val detail: String,
    val release: GithubRelease?,
)

/** 查询 GitHub releases/latest 并与本机版本比较（IO 线程，失败给可重试文案）。 */
private suspend fun fetchLatestRelease(currentVersion: String): UpdateCheckResult =
    withContext(Dispatchers.IO) {
        runCatching {
            val conn = java.net.URL(GithubReleaseParser.LATEST_API)
                .openConnection() as java.net.HttpURLConnection
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", "MuMusic/$currentVersion")
            val code = conn.responseCode
            val release = if (code in 200..299) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                GithubReleaseParser.parse(body)
                    ?: fetchLatestViaRedirect(currentVersion)
            } else {
                // 403 多为 API 未认证限流，走重定向兜底
                fetchLatestViaRedirect(currentVersion)
            }
            val published = release.publishedAt.take(10)
            when (VersionCompare.status(currentVersion, release.tag)) {
                UpdateStatus.UPDATE_AVAILABLE -> UpdateCheckResult(
                    headline = "发现新版本 ${release.tag}",
                    detail = listOf(
                        release.name.takeIf { it.isNotBlank() },
                        published.takeIf { it.isNotBlank() }?.let { "发布于 $it" },
                    ).filterNotNull().joinToString(" · "),
                    release = release,
                )
                UpdateStatus.UP_TO_DATE -> UpdateCheckResult(
                    headline = "已是最新版本",
                    detail = "GitHub 最新正式版 ${release.tag}，与本机 v$currentVersion 一致。",
                    release = null,
                )
                UpdateStatus.LOCAL_AHEAD -> UpdateCheckResult(
                    headline = "本机版本高于正式版",
                    detail = "本机 v$currentVersion，GitHub 最新正式版 ${release.tag}。",
                    release = null,
                )
                UpdateStatus.UNKNOWN -> UpdateCheckResult(
                    headline = "无法比较版本",
                    detail = "GitHub 最新正式版 ${release.tag}，本机 v$currentVersion，可打开下载页确认。",
                    release = release,
                )
            }
        }.getOrElse { e ->
            UpdateCheckResult(
                headline = "检查更新失败",
                detail = (e.message ?: e.javaClass.simpleName) + "。检查网络后点「检查更新」重试。",
                release = null,
            )
        }
    }


/** API 失败（403 限流等）兜底：releases/latest 重定向解析 tag，不走 API。 */
private fun fetchLatestViaRedirect(currentVersion: String): GithubRelease {
    val conn = java.net.URL(GithubReleaseParser.LATEST_PAGE)
        .openConnection() as java.net.HttpURLConnection
    conn.instanceFollowRedirects = false
    conn.requestMethod = "HEAD"
    conn.connectTimeout = 10_000
    conn.readTimeout = 15_000
    conn.setRequestProperty("User-Agent", "MuMusic/$currentVersion")
    val location = conn.getHeaderField("Location")
    conn.disconnect()
    return GithubReleaseParser.parseLatestRedirect(location)
        ?: throw IllegalStateException("无法解析最新版本")
}

/** APP 内下载 APK 到 cacheDir/update，进度回调 0..1，可取消，校验大小。 */
private suspend fun downloadUpdateApk(
    ctx: android.content.Context,
    release: GithubRelease,
    onProgress: (Float) -> Unit,
): java.io.File = withContext(Dispatchers.IO) {
    require(release.apkUrl.startsWith("https://github.com/")) { "下载地址异常" }
    val dir = java.io.File(ctx.cacheDir, "update").apply { mkdirs() }
    val target = java.io.File(dir, "MuMusic-${release.tag}.apk")
    val part = java.io.File(dir, target.name + ".part")
    val conn = java.net.URL(release.apkUrl).openConnection() as java.net.HttpURLConnection
    conn.connectTimeout = 15_000
    conn.readTimeout = 30_000
    conn.setRequestProperty("User-Agent", "MuMusic")
    val code = conn.responseCode
    if (code !in 200..299) throw IllegalStateException("下载返回 HTTP $code")
    val total = conn.contentLengthLong
    var done = 0L
    try {
        conn.inputStream.use { input ->
            part.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    if (total > 0) {
                        val f = (done.toFloat() / total).coerceIn(0f, 1f)
                        withContext(Dispatchers.Main) { onProgress(f) }
                    }
                }
            }
        }
    } catch (e: Exception) {
        part.delete()
        throw e
    }
    if (total > 0 && done != total) {
        part.delete()
        throw IllegalStateException("下载不完整（$done/$total）")
    }
    if (done < 1_000_000) {
        part.delete()
        throw IllegalStateException("下载文件异常（${done}B）")
    }
    if (target.exists()) target.delete()
    check(part.renameTo(target)) { "保存下载文件失败" }
    target
}

/** 拉起系统覆盖安装；未授权未知来源时先引导授权页。 */
private fun installApk(ctx: android.content.Context, apk: java.io.File) {
    if (android.os.Build.VERSION.SDK_INT >= 26 &&
        !ctx.packageManager.canRequestPackageInstalls()
    ) {
        Toast.makeText(ctx, "请先允许 MuMusic 安装未知应用，再点一次下载安装", Toast.LENGTH_LONG).show()
        runCatching {
            ctx.startActivity(
                Intent(
                    android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${ctx.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
        return
    }
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
    ctx.startActivity(
        Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        },
    )
}
