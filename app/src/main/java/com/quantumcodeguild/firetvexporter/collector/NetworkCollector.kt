package com.quantumcodeguild.firetvexporter.collector

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.quantumcodeguild.firetvexporter.exposition.MetricFamily
import com.quantumcodeguild.firetvexporter.exposition.MetricSample
import com.quantumcodeguild.firetvexporter.exposition.MetricType
import com.quantumcodeguild.firetvexporter.util.ProcReader
import java.io.File

class NetworkCollector : Collector {
    override fun name(): String = "network"

    override fun collect(ctx: CollectorContext): List<MetricFamily> {
        val families = mutableListOf<MetricFamily>()

        // 1. TrafficStats + /sys/class/net/<iface>/statistics/rx_bytes|tx_bytes
        val rxSamples = mutableListOf<MetricSample>()
        val txSamples = mutableListOf<MetricSample>()

        val totalRx = try {
            TrafficStats.getTotalRxBytes()
        } catch (_: Exception) {
            TrafficStats.UNSUPPORTED.toLong()
        }
        val totalTx = try {
            TrafficStats.getTotalTxBytes()
        } catch (_: Exception) {
            TrafficStats.UNSUPPORTED.toLong()
        }

        if (totalRx != TrafficStats.UNSUPPORTED.toLong() && totalRx >= 0L) {
            rxSamples.add(MetricSample(mapOf("iface" to "all"), totalRx.toDouble()))
        }
        if (totalTx != TrafficStats.UNSUPPORTED.toLong() && totalTx >= 0L) {
            txSamples.add(MetricSample(mapOf("iface" to "all"), totalTx.toDouble()))
        }

        collectSysfsNetStats(rxSamples, txSamples)

        if (rxSamples.isNotEmpty()) {
            families.add(
                MetricFamily(
                    name = "firetv_network_receive_bytes_total",
                    help = "Network bytes received per interface.",
                    type = MetricType.COUNTER,
                    samples = rxSamples
                )
            )
        }
        if (txSamples.isNotEmpty()) {
            families.add(
                MetricFamily(
                    name = "firetv_network_transmit_bytes_total",
                    help = "Network bytes transmitted per interface.",
                    type = MetricType.COUNTER,
                    samples = txSamples
                )
            )
        }

        // 2. Network connectivity state
        val connectedTypes = collectConnectivity(ctx.appContext)
        families.add(
            MetricFamily(
                name = "firetv_network_connected",
                help = "Whether a network transport type is currently connected (1=connected, 0=disconnected).",
                type = MetricType.GAUGE,
                samples = listOf("wifi", "ethernet", "vpn", "mobile").map { type ->
                    MetricSample(
                        labels = mapOf("type" to type),
                        value = if (type in connectedTypes) 1.0 else 0.0
                    )
                }
            )
        )

        // 3. Wi-Fi RSSI (only attempt if Wi-Fi is connected or enabled)
        if ("wifi" in connectedTypes) {
            val rssi = readWifiRssi(ctx)
            if (rssi != null) {
                families.add(
                    MetricFamily.gauge(
                        name = "firetv_network_wifi_signal_dbm",
                        help = "Current Wi-Fi received signal strength indicator (RSSI) in dBm.",
                        value = rssi.toDouble()
                    )
                )
            }
        }

        return families
    }

    private fun collectSysfsNetStats(
        rxSamples: MutableList<MetricSample>,
        txSamples: MutableList<MetricSample>
    ) {
        try {
            val netDir = File("/sys/class/net")
            val ifaces = netDir.listFiles { f -> f.isDirectory && f.name != "all" }
                ?.sortedBy { it.name } ?: return
            for (ifaceDir in ifaces) {
                val rx = ProcReader.readTextFile(File(ifaceDir, "statistics/rx_bytes"))?.trim()?.toLongOrNull()
                val tx = ProcReader.readTextFile(File(ifaceDir, "statistics/tx_bytes"))?.trim()?.toLongOrNull()
                if (rx != null && rx >= 0L) {
                    rxSamples.add(MetricSample(mapOf("iface" to ifaceDir.name), rx.toDouble()))
                }
                if (tx != null && tx >= 0L) {
                    txSamples.add(MetricSample(mapOf("iface" to ifaceDir.name), tx.toDouble()))
                }
            }
        } catch (_: Exception) {
        }
    }

    @Suppress("DEPRECATION")
    private fun collectConnectivity(context: Context): Set<String> {
        val connected = mutableSetOf<String>()
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return connected
            val networks = cm.allNetworks.toMutableList()
            cm.activeNetwork?.let { active ->
                if (active !in networks) networks.add(active)
            }
            for (net in networks) {
                val caps = cm.getNetworkCapabilities(net) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) connected.add("wifi")
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) connected.add("ethernet")
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) connected.add("vpn")
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) connected.add("mobile")
            }
        } catch (_: Exception) {
        }
        return connected
    }

    @Suppress("DEPRECATION")
    private fun readWifiRssi(ctx: CollectorContext): Int? {
        try {
            val wm = ctx.appContext.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            if (wm != null) {
                val info: WifiInfo? = wm.connectionInfo
                if (info != null) {
                    val rssi = info.rssi
                    if (rssi != -127 && rssi in -120..0) {
                        return rssi
                    }
                }
            }
        } catch (se: SecurityException) {
            ctx.stats.incrementCollectorError(name(), "wifi rssi permission denied: ${se.message}")
            return null
        } catch (e: Exception) {
            ctx.stats.incrementCollectorError(name(), "wifi rssi unavailable: ${e.message}")
            return null
        }

        // Fallback on API 29+ via NetworkCapabilities.signalStrength if available
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val cm = ctx.appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                val active = cm?.activeNetwork
                val caps = active?.let { cm.getNetworkCapabilities(it) }
                if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    val signal = caps.signalStrength
                    if (signal != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED && signal in -120..0) {
                        return signal
                    }
                }
            } catch (_: Exception) {
            }
        }

        // On Android 12+, getting RSSI without location permission often returns -127
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ctx.stats.incrementCollectorError(name(), "wifi rssi unavailable (location permission may be required)")
        }
        return null
    }
}
