package com.mgxd.mirror.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log

/**
 * 网络状态检测。
 * 用于「无网时不回复、给出离线提示」的逻辑（不再使用本地兜底回复），
 * 以及聊天页顶部「另一个我」的在线状态。
 */
object NetworkMonitor {

    private const val TAG = "NetworkMonitor"

    /** 当前是否有可用网络（含 Wi-Fi / 移动数据） */
    fun isOnline(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true // 拿不到服务时不阻断正常流程
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /**
     * 监听网络变化（Wi-Fi 连上/断开、移动数据开关都会触发）。
     *
     * @param onChange 回调在 Binder 线程执行，只适合写 StateFlow 这类线程安全操作
     * @return 注销函数，务必在 onDispose 里调用，避免泄漏
     */
    fun observe(context: Context, onChange: () -> Unit): () -> Unit {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return {}
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = onChange()
            override fun onLost(network: Network) = onChange()
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = onChange()
        }
        return try {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(request, callback)
            val unregister: () -> Unit = {
                runCatching { cm.unregisterNetworkCallback(callback) }
                Unit
            }
            unregister
        } catch (e: Exception) {
            Log.w(TAG, "注册网络监听失败", e)
            val noop: () -> Unit = {}
            noop
        }
    }
}