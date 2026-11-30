package com.quantumcodeguild.firetvexporter.util

import java.net.Inet4Address
import java.net.NetworkInterface

object NetworkUtils {
    fun getLanIpAddress(): String {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList() ?: return "127.0.0.1"
            val candidates = mutableListOf<Pair<Int, String>>()

            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                val name = iface.name.lowercase()
                val priorityBase = when {
                    name.startsWith("eth") -> 0
                    name.startsWith("wlan") -> 1
                    else -> 2
                }
                for (addr in iface.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        val host = addr.hostAddress ?: continue
                        val sitePriority = if (addr.isSiteLocalAddress) 0 else 10
                        candidates.add((priorityBase + sitePriority) to host)
                    }
                }
            }
            candidates.minByOrNull { it.first }?.second ?: "127.0.0.1"
        } catch (e: Exception) {
            AppLog.d("Failed to resolve LAN IP: ${e.message}")
            "127.0.0.1"
        }
    }
}
