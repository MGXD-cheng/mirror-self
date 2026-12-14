package com.mgxd.mirror

import android.app.Application
import com.mgxd.mirror.util.CrashHandler
import com.mgxd.mirror.util.NotificationHelper
import com.mgxd.mirror.worker.WorkerScheduler

/**
 * 应用入口：安装崩溃捕获、初始化通知渠道、调度后台任务。
 *
 * 注意：这里的每一步都做容错处理——启动阶段任何非致命异常都不应该让应用直接闪退。
 */
class MirrorApp : Application() {

    override fun onCreate() {
        super.onCreate()

        // 1. 最先安装崩溃捕获，保证后续任何异常都能留下现场
        runCatching { CrashHandler.install(this) }

        // 2. 通知渠道（失败不影响使用）
        runCatching { NotificationHelper.ensureChannels(this) }

        // 3. 后台任务调度（WorkManager 初始化异常不应阻断启动）
        runCatching { WorkerScheduler.scheduleAll(this) }
    }
}