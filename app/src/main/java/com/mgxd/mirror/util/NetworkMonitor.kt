package com.mgxd.mirror.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/**
 * 网络状态检测。
 * 用于「无网时不回复、给出离线提示」的逻辑（不再使用本地兜底回复）。
 */
object NetworkMonitor {

    /** 当前是否有可用网络（含 Wi-Fi / 移动数据） */
    fun isOnline(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true // 拿不到服务时不阻断正常流程
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}