package com.cinewall.tv.data

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import com.cinewall.tv.BuildConfig
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 应用内更新。
 *
 * 迭代闭环的关键一环：装完就一直停在旧包，等于没有发布渠道。这里直接读 GitHub Releases
 * 的 `latest`，比对版本号，给出「下载并安装」——不依赖任何应用市场。
 *
 * 只有「有新版本」才返回内容，网络失败/限流一律当作「没查到」，绝不拿更新提示打扰用户。
 */
object Updater {

    private const val REPO = "https://github.com/zt1115798334/CineWall"
    private const val API = "https://api.github.com/repos/zt1115798334/CineWall/releases/latest"

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    /** 新版信息。`apkUrl` 为空表示这个 release 没挂安装包，只能开网页。 */
    data class Release(
        val tag: String,
        val pageUrl: String,
        val apkUrl: String,
        val sizeText: String,
        val notes: String
    )

    /**
     * 把 `v0.21.0` / `0.21.0` 这种 tag 转成可比较的整数。
     * 主次修订各占两位（0.21.0 → 2100），够用到 99.99.99。
     */
    fun codeOf(version: String): Int {
        val nums = version.trim().removePrefix("v").removePrefix("V")
            .split('.', '-', '+')
            .mapNotNull { it.takeWhile { c -> c.isDigit() }.toIntOrNull() }
        if (nums.isEmpty()) return 0
        val major = nums.getOrElse(0) { 0 }
        val minor = nums.getOrElse(1) { 0 }
        val patch = nums.getOrElse(2) { 0 }
        return major * 10_000 + minor * 100 + patch
    }

    /** 当前 App 的版本号（debug 与 release 共用同一份代码，取 BuildConfig 即可）。 */
    fun currentCode(): Int = codeOf(BuildConfig.VERSION_NAME)

    fun currentName(): String = BuildConfig.VERSION_NAME

    /**
     * 查最新版。返回 null = 已是最新（或接口没给可用版本）。
     * 抛异常 = 网络/解析失败，由调用方决定怎么提示。
     */
    fun latest(): Release? {
        val request = Request.Builder()
            .url(API)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "CineWall/${BuildConfig.VERSION_NAME}")
            .build()
        client.newCall(request).execute().use { response ->
            // 403 = 这个出口 IP 把 GitHub API 的匿名额度用光了（很常见），
            // 换「网页重定向」那条路照样能拿到版本号，不必让用户等一小时。
            if (!response.isSuccessful) return latestByRedirect()
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) return null
            val json = JSONObject(body)
            val tag = json.optString("tag_name").ifBlank { json.optString("name") }
            if (tag.isBlank()) return null
            if (codeOf(tag) <= currentCode()) return null

            var apkUrl = ""
            var size = ""
            val assets = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.optJSONObject(i) ?: continue
                    val name = a.optString("name")
                    val url = a.optString("browser_download_url")
                    if (url.isNotBlank() && name.endsWith(".apk", ignoreCase = true)) {
                        apkUrl = url
                        val bytes = a.optLong("size")
                        if (bytes > 0) size = "%.1f MB".format(bytes / 1024.0 / 1024.0)
                        break
                    }
                }
            }
            val notes = json.optString("body").trim().lines().take(6).joinToString("\n")
            return Release(
                tag = tag.removePrefix("v"),
                pageUrl = json.optString("html_url"),
                apkUrl = apkUrl,
                sizeText = size,
                notes = notes
            )
        }
    }

    /**
     * 兜底：`/releases/latest` 的 302 会直接指向最新 tag，这一路不消耗 API 配额。
     * 安装包路径按发布约定推算（`CineWall-<版本>.apk`），所以发布时 asset 必须用这个名字。
     */
    private fun latestByRedirect(): Release? {
        val bare = client.newBuilder().followRedirects(false).followSslRedirects(false).build()
        val request = Request.Builder().url("$REPO/releases/latest").build()
        bare.newCall(request).execute().use { response ->
            val location = response.header("Location").orEmpty()
            if (!location.contains("/tag/")) return null
            val tag = location.substringAfterLast('/').trim()
            if (tag.isBlank()) return null
            if (codeOf(tag) <= currentCode()) return null
            val plain = tag.removePrefix("v")
            return Release(
                tag = plain,
                pageUrl = "$REPO/releases/tag/$tag",
                apkUrl = "$REPO/releases/download/$tag/CineWall-$plain.apk",
                sizeText = "",
                notes = ""
            )
        }
    }

    // ------------------------------------------------------------------ 下载安装

    /**
     * 用系统的 DownloadManager 下安装包（断点续传、通知栏进度都是系统给的，比自己写稳）。
     * 落到 App 私有外部目录，下完用 FileProvider 递给安装器。
     */
    fun downloadApk(context: Context, release: Release): Long {
        val url = release.apkUrl.ifBlank { return -1L }
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "update")
        dir.mkdirs()
        val target = File(dir, "CineWall-${release.tag}.apk")
        if (target.exists()) target.delete()

        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle("CineWall ${release.tag}")
            .setDescription("正在下载新版本…")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, "update/${target.name}")
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        return dm.enqueue(request)
    }

    /** 查下载进度：返回 (已下载字节, 总字节)。总字节 0 表示还不知道。 */
    fun progress(context: Context, downloadId: Long): Pair<Long, Long> {
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val cursor = runCatching {
            dm.query(DownloadManager.Query().setFilterById(downloadId))
        }.getOrNull() ?: return 0L to 0L
        cursor.use { c ->
            if (!c.moveToFirst()) return 0L to 0L
            val done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
            val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
            return done to total
        }
    }

    /** 下载完成没：按文件在不在判断，比查数据库状态更抗「系统清理任务」。 */
    fun downloadedFile(context: Context, release: Release): File? {
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "update")
        val f = File(dir, "CineWall-${release.tag}.apk")
        return if (f.exists() && f.length() > 1_000_000L) f else null
    }

    /**
     * 拉起系统安装器。Android 8+ 要先有「安装未知应用」授权，
     * 没授权就跳去授权页，回来再点一次即可。
     */
    fun install(context: Context, file: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val pm = context.packageManager
            if (!pm.canRequestPackageInstalls()) {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
                return false
            }
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent) }.isSuccess
    }
}
