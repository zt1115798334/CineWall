package com.cinewall.tv

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 崩溃兜底。
 *
 * 上线前必须有这一层：现在的 App 会跑 99 个加固 spider 包、要在几十个站点之间切解析链，
 * 任何一处 `UnsatisfiedLinkError` / `OutOfMemoryError` 都会让画面直接消失，
 * 用户唯一能提供的信息就是「闪退了」。这里把栈写进 `filesDir/last-crash.txt`，
 * 并把 [CrashActivity] 拉到前台，用户照着屏幕念一段就能定位。
 */
object CrashGuard {

    private const val FILE_NAME = "last-crash.txt"

    fun install(app: Application) {
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            val written = runCatching { write(app, thread, error) }.isSuccess
            // 先把崩溃页推到前台再杀进程：顺序反了系统只会弹「应用已停止运行」。
            val shown = written && runCatching {
                app.startActivity(
                    Intent(app, CrashActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                )
            }.isSuccess
            if (shown) runCatching { Thread.sleep(500) }
            // 不转交给系统默认处理器：那会盖一层「应用无响应/已停止」对话框，把栈盖住。
            Process.killProcess(Process.myPid())
            kotlin.system.exitProcess(10)
        }
    }

    fun read(context: Context): String = runCatching {
        crashFile(context).takeIf { it.exists() }?.readText().orEmpty()
    }.getOrDefault("")

    fun clear(context: Context) {
        runCatching { crashFile(context).delete() }
    }

    private fun crashFile(context: Context) = File(context.filesDir, FILE_NAME)

    private fun write(context: Context, thread: Thread, error: Throwable) {
        val text = buildString {
            appendLine("时间：${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
            appendLine("版本：${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）")
            appendLine("机型：${Build.MANUFACTURER} ${Build.MODEL}　Android ${Build.VERSION.RELEASE}（SDK ${Build.VERSION.SDK_INT}）")
            appendLine("线程：${thread.name}")
            appendLine()
            appendLine(error.stackTraceToString())
        }
        crashFile(context).writeText(text)
    }
}
