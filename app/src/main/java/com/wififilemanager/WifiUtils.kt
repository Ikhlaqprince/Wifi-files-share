package com.wififilemanager

import android.content.Context
import java.net.Inet4Address
import java.net.NetworkInterface

object WifiUtils {
    fun getWifiIp(ctx: Context): String {
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            for (iface in ifaces) {
                if (!iface.isUp || iface.isLoopback) continue
                val name = iface.name.lowercase()
                if (name.contains("wlan") || name.contains("wifi") || name.contains("eth")) {
                    for (addr in iface.inetAddresses) {
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            return addr.hostAddress ?: "127.0.0.1"
                        }
                    }
                }
            }
        } catch (_: Exception) {}
        return "127.0.0.1"
    }
}
