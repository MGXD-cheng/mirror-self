package com.mgxd.mirror.util

import android.content.Context
import android.os.Build
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 全局崩溃捕获：把未捕获异常写成文件放到 Download/MirrorSelf/crash-*.txt。
 *
 * 目的：真机闪退时用户不用连电脑抓日志，直接把文件发给开发者即可定位。
 * 记录完仍交给系统默认处理（保持正常的崩溃行为，不影响系统统计）。
 */
object CrashHandler {

    fun install(context: Context) {
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val stack = StringWriter().also { sw ->
                    PrintWriter(sw).use { throwable.printStackTrace(it) }
                }.toString()
                val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
                val report = buildString {
                    append("=== MirrorSelf 崩溃报告 ===\n")
                    append("时间: ").append(time).append('\n')
                    append("线程: ").append(thread.name).append('\n')
                    append("设备: ").append(Build.MANUFACTURER).append(' ')
                        .append(Build.MODEL).append(" / Android ")
                        .append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
                    append("\n--- 堆栈 ---\n").append(stack)
                }
                val name = "crash-" + System.currentTimeMillis() + ".txt"
                FileExporter.saveToDownloads(appContext, name, report)
            } catch (e: Exception) {
                // 记录失败也不能再抛，避免二次崩溃
            }
            previous?.uncaughtException(thread, throwable)
        }
    }
}