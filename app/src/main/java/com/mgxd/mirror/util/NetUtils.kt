package com.mgxd.mirror.util

import java.net.Inet4Address
import java.net.NetworkInterface

/** 网络工具：获取本机局域网 IPv4 地址。 */
object NetUtils {

    /** 返回第一个可用的局域网 IPv4 地址（如 192.168.1.23），取不到返回 null */
    fun localIpAddress(): String? {
        return try {
            NetworkInterface.getNetworkInterfaces()?.toList()
                ?.filter { it.isUp && !it.isLoopback && !it.isVirtual }
                ?.flatMap { it.inetAddresses.toList() }
                ?.filterIsInstance<Inet4Address>()
                ?.firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
                ?.hostAddress
        } catch (e: Exception) {
            null
        }
    }
}